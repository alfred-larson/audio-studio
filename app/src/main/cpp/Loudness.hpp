#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <limits>
#include <vector>

namespace studio {

// Stereo at the renderer's fixed 48 kHz rate. Coefficients and measurement
// windows follow ITU-R BS.1770-6, Annex 1 Tables 1-2, Annex 2 (4x FIR).
// This meter belongs to a private offline renderer, never the audio callback.
class Loudness {
    static constexpr int hop = 4800;
    static constexpr double quiet = -std::numeric_limits<double>::infinity();

    struct Weight {
        double s1 = 0, s2 = 0, t1 = 0, t2 = 0;
        double filter(double x) {
            const double a = 1.53512485958697 * x + s1;
            s1 = -2.69169618940638 * x + 1.69065929318241 * a + s2;
            s2 = 1.19839281085285 * x - 0.73248077421585 * a;
            const double y = a + t1;
            t1 = -2.0 * a + 1.99004745483398 * y + t2;
            t2 = a - 0.99007225036621 * y;
            return y;
        }
    };

    // Four phases, with phases 2 and 3 equal to the reverse of 1 and 0.
    // These signed integer coefficients represent exact multiples of 2^-13.
    struct Peaks {
        static constexpr int p[12] = {14,90,-161,272,-487,1125,7964,-838,390,-218,122,-68};
        static constexpr int q[12] = {-239,240,-424,730,-1364,3810,6388,-1641,832,-477,271,-155};
        double history[24] {};
        int index = 0;
        double peak = 0;
        void push(double value) {
            history[index] = history[index + 12] = value;
            if (++index == 12) index = 0;
            const double* samples = history + index;
            double a = 0, b = 0, c = 0, d = 0;
            for (int i = 0; i < 12; ++i) {
                a += samples[i] * p[i];
                b += samples[i] * q[i];
                c += samples[i] * q[11-i];
                d += samples[i] * p[11-i];
            }
            peak = std::max(peak, std::max(std::max(std::abs(a), std::abs(b)),
                                            std::max(std::abs(c), std::abs(d))));
        }
        double maximum() const {
            auto tail = *this;
            for (int i = 0; i < 11; ++i) tail.push(0);
            return tail.peak / 8192.0;
        }
    };

    Weight filterL, filterR;
    Peaks peaksL, peaksR;
    int64_t frames = 0, clipped = 0, peakAt = 0;
    double sumL = 0, sumR = 0, cross = 0, samplePeak = 0;
    std::array<double, 30> slices {};
    std::vector<double> blocks;
    int offset = 0;
    double energy = 0, shortMax = 0, momentaryMax = 0;

    static double powerDb(double power) { return power > 0 ? 10.0 * std::log10(power) : quiet; }
    static double lufs(double energy) { return powerDb(energy) - .691; }

    void pushSlice() {
        slices[offset] = energy / hop;
        energy = 0;
        offset = (offset + 1) % 30;
        if (frames < 4 * hop) return;
        double momentary = 0;
        for (int i = 1; i <= 4; ++i) momentary += slices[(offset + 30 - i) % 30];
        blocks.push_back(momentary / 4);
        momentaryMax = std::max(momentaryMax, momentary / 4);
        if (frames >= 30 * hop) {
            double total = 0;
            for (auto v : slices) total += v;
            shortMax = std::max(shortMax, total / 30);
        }
    }

    double meanAbove(double threshold) const {
        double total = 0;
        size_t used = 0;
        for (auto block : blocks) {
            if (block > threshold) { ++used; total += block; }
        }
        return used ? total / used : 0;
    }

public:
    bool process(const float* stereo, int count) {
        if (!stereo || count < 0) return false;
        for (int i = 0; i < count; ++i) {
            const double l = stereo[2*i], r = stereo[2*i+1];
            if (!std::isfinite(l) || !std::isfinite(r)) return false;
            const double peak = std::max(std::abs(l), std::abs(r));
            if (peak > samplePeak) { samplePeak = peak; peakAt = frames; }
            if (peak > 1) ++clipped;
            peaksL.push(l);
            peaksR.push(r);
            sumL += l*l;
            sumR += r*r;
            cross += l*r;
            const double a = filterL.filter(l), b = filterR.filter(r);
            energy += a*a + b*b;
            if (++frames % hop == 0) pushSlice();
        }
        return true;
    }

    // Only complete 400 ms windows count. A too-short or silent clip has
    // no integrated result. An absent stereo channel has no correlation.
    double integrated() const {
        const double floor = std::pow(10.0, (-70.0 + .691) * .1);
        const double relative = meanAbove(floor) * .1;
        return lufs(meanAbove(std::max(relative, floor)));
    }

    std::vector<double> report() const {
        if (!frames) return {};
        const double tp = std::max(samplePeak, std::max(peaksL.maximum(), peaksR.maximum()));
        const double correlation = sumL > 0 && sumR > 0 ?
            std::clamp(cross / std::sqrt(sumL * sumR), -1.0, 1.0) :
            std::numeric_limits<double>::quiet_NaN();
        // Keep this order in sync with LoudnessReport.read in Kotlin.
        std::vector<double> out = {
            static_cast<double>(frames), integrated(), powerDb(samplePeak * samplePeak), powerDb(tp * tp),
            powerDb(sumL / frames), powerDb(sumR / frames), correlation, lufs(momentaryMax), lufs(shortMax),
            static_cast<double>(clipped), static_cast<double>(peakAt)
        };
        // At most 180 display bins, independent of track length.
        const size_t bins = std::min<size_t>(180, blocks.size());
        for (size_t i = 0; i < bins; ++i) {
            const size_t first = i * blocks.size() / bins;
            const size_t end = (i + 1) * blocks.size() / bins;
            double sum = 0;
            for (size_t j = first; j < end; ++j) sum += blocks[j];
            out.push_back(lufs(sum / (end - first)));
        }
        return out;
    }
};

} // namespace studio
