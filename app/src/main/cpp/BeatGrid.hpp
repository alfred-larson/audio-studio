#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <numeric>
#include <vector>

namespace studio {

struct TempoEstimate {
    double bpm = 0;
    double phaseFrames = 0;
    double confidence = 0;
};

// One-shot analysis of decoded stereo PCM only. No allocations, locks or
// scanning are introduced on the playback thread.
namespace beat {
constexpr int rate = 48000;
constexpr int hop = 240;
constexpr int frequency = rate / hop;
constexpr int maximumSeconds = 64;
constexpr int minimumSeconds = 4;
constexpr int minLag = frequency * 60 / 240;
constexpr int maxLag = frequency * 60 / 50;

struct Channel {
    float bass = 0, body = 0;

    void accumulate(float x, std::array<double, 3>& band) {
        if (!std::isfinite(x)) x = 0;
        x = std::clamp(x, -4.f, 4.f);
        bass += .0233f * (x - bass);
        body += .24f * (x - body);
        band[0] += bass * bass;
        band[1] += (body - bass) * (body - bass);
        band[2] += (x - body) * (x - body);
    }
};

// Compression keeps soft transients, and positive differences reject steady
// sound. Squaring both channels separately also handles antiphase stereo.
inline std::vector<double> attacks(const float* stereo, int count) {
    std::vector<double> flux(count);
    Channel left, right;
    std::array<double, 3> prior{}, before{};
    constexpr double weight[] = {1.45, .90, .60};
    for (int i = 0; i < count; ++i) {
        std::array<double, 3> band{};
        for (int j = 0; j < hop; ++j) {
            left.accumulate(*stereo++, band);
            right.accumulate(*stereo++, band);
        }
        for (int b = 0; b < 3; ++b) {
            double level = std::sqrt(std::sqrt(band[b] / (hop * 2) + 1e-10));
            double change = std::max(0., level - std::max(prior[b], before[b]));
            flux[i] += weight[b] * change;
            before[b] = prior[b];
            prior[b] = level;
        }
    }
    std::vector<double> sum(count + 1);
    std::partial_sum(flux.begin(), flux.end(), sum.begin() + 1);
    for (int i = 0; i < count; ++i) {
        int begin = std::max(i - 18, 0), end = std::min(i + 19, count);
        double floor = 1.65 * (sum[end] - sum[begin]) / (end - begin);
        flux[i] = std::max(0., flux[i] - floor - .003);
    }
    return flux;
}

inline std::vector<double> correlation(const std::vector<double>& flux) {
    int n = static_cast<int>(flux.size());
    std::vector<double> smooth(n), power(n + 1);
    for (int i = 0; i < n; ++i) {
        for (int d = -3; d <= 3; ++d) {
            int k = i + d;
            if (k >= 0 && k < n) smooth[i] += (4 - std::abs(d)) * flux[k];
        }
    }
    double mean = std::accumulate(smooth.begin(), smooth.end(), 0.) / n;
    for (int i = 0; i < n; ++i) {
        smooth[i] -= mean;
        power[i + 1] = power[i] + smooth[i] * smooth[i];
    }
    int limit = std::min(maxLag * 8 + 1, n / 2);
    std::vector<double> result(limit + 1);
    for (int lag = minLag / 3; lag <= limit; ++lag) {
        double product = 0;
        for (int j = 0; j < n - lag; ++j) product += smooth[j] * smooth[j + lag];
        double denom = std::sqrt(power[n - lag] * (power[n] - power[lag]));
        result[lag] = denom < 1e-12 ? 0 : product / denom;
    }
    return result;
}

inline double at(const std::vector<double>& curve, double x) {
    int i = static_cast<int>(x);
    if (i < 0 || i + 1 >= static_cast<int>(curve.size())) return 0.;
    return curve[i] + (x - i) * (curve[i + 1] - curve[i]);
}

struct Peak {
    double time;
    double strength;
};

inline TempoEstimate analyze(const float* stereo, int64_t frames) {
    if (!stereo || frames < rate * minimumSeconds) return {};
    int count = static_cast<int>(std::min<int64_t>(maximumSeconds * frequency, frames / hop));
    int64_t offset = std::min<int64_t>(rate * 16, (frames - count * hop) / 4);
    auto flux = attacks(stereo + 2 * offset, count);
    auto maximum = *std::max_element(flux.begin(), flux.end());
    if (maximum < .02) return {};
    std::vector<Peak> peaks;
    for (int i = 0; i < count; ++i) {
        if (flux[i] < .05 * maximum) continue;
        int from = std::max(0, i - 4), to = std::min(count, i + 5);
        if (std::max_element(flux.begin() + from, flux.begin() + to) != flux.begin() + i) continue;
        auto time = i + .5;
        if (i > 0 && i < count - 1) {
            time += (flux[i + 1] - flux[i - 1]) / (flux[i - 1] + flux[i] + flux[i + 1]);
        }
        peaks.push_back({time, flux[i] / maximum});
    }
    if (peaks.size() < 5) return {};

    auto curve = correlation(flux);
    double best = 0, period = 0;
    for (int tick = minLag * 16; tick <= maxLag * 16; ++tick) {
        double lag = tick / 16.;
        double score = 0, normalization = 0;
        for (int k = 1; k <= 8 && k * lag < curve.size() - 1; ++k) {
            double weight = 1. / k;
            score += weight * std::max(0., at(curve, k * lag));
            normalization += weight;
        }
        if (normalization < 1.) continue;
        score /= normalization;
        score -= .27 * std::max(0., at(curve, lag / 2));
        score -= .18 * std::max(0., at(curve, lag / 3));
        if (score > best) {
            best = score;
            period = lag;
        }
    }
    if (best < .13) return {};

    // Fold onsets onto one turn of the clock. A short neighborhood absorbs
    // jitter. Regression on the strongest attack near each beat refines tempo.
    const int bins = static_cast<int>(std::round(period));
    std::vector<double> phase(bins);
    for (auto& peak : peaks) {
        int center = static_cast<int>(std::round(peak.time / period * bins)) % bins;
        for (int d = -5; d <= 5; ++d) {
            phase[(center + d + bins) % bins] += peak.strength * (6 - std::abs(d));
        }
    }
    double anchor = std::distance(phase.begin(), std::max_element(phase.begin(), phase.end())) * period / bins;
    double support = 0, residual = 0;
    for (int pass = 0; pass < 3; ++pass) {
        double radius = std::min(period * .16, pass > 0 ? 6. : 10.);
        int beats = static_cast<int>(std::ceil(count / period)) + 2;
        std::vector<Peak> candidates(beats);
        for (auto& peak : peaks) {
            int k = static_cast<int>(std::round((peak.time - anchor) / period));
            if (k < -1 || k + 1 >= beats) continue;
            double distance = std::abs(peak.time - (anchor + k * period));
            if (distance > radius) continue;
            double weight = peak.strength * (1. - .65 * distance / radius);
            if (weight > candidates[k + 1].strength) candidates[k + 1] = {peak.time, weight};
        }
        int hits = 0;
        double w = 0, x = 0, y = 0, xx = 0, xy = 0;
        for (int i = 0; i < beats; ++i) {
            double strength = candidates[i].strength;
            if (strength < .07) continue;
            double pos = candidates[i].time;
            double tick = i - 1;
            ++hits;
            w += strength;
            x += strength * tick;
            y += strength * pos;
            xx += strength * tick * tick;
            xy += strength * tick * pos;
        }
        double denom = w * xx - x * x;
        if (hits < 5 || denom < .0001) return {};
        double refined = (w * xy - x * y) / denom;
        if (!std::isfinite(refined) || std::abs(refined - period) > 2.0) return {};
        period = refined;
        anchor = (y - x * period) / w;
        support = std::min(1., hits * period / count);
        residual = 0;
        for (int i = 0; i < beats; ++i) {
            double err = candidates[i].time - (anchor + (i - 1) * period);
            if (candidates[i].strength >= .07) residual += candidates[i].strength * err * err;
        }
        residual = std::sqrt(residual / w);
    }
    if (support < .32 || residual > 3.9) return {};
    double tempo = frequency * 60 / period;
    double quantized = std::round(tempo);
    if (std::abs(tempo - quantized) < .06) {
        // Preserve the phase at the center when rounding an exact grid.
        auto pivot = count * .5;
        double next = frequency * 60 / quantized;
        anchor += (pivot - anchor) / period * (period - next);
        period = next;
        tempo = quantized;
    }
    if (tempo < 50. || tempo > 240.) return {};
    double length = period * hop;
    double start = std::fmod(offset + anchor * hop, length);
    if (start < 0) start += length;
    double confidence = std::clamp(.65 * best + .35 * support - residual * .033, 0., 1.);
    return {tempo, start, confidence};
}
} // namespace beat
} // namespace studio
