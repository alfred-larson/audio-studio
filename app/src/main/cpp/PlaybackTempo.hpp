#pragma once

// Tempo estimator adapted to C++ from taktus 0.1.0, Copyright 2026 Shakib Bin
// Kabir, Apache-2.0. See assets/licenses/taktus.txt for the license and notice.
// Changes: use the studio stereo FFT, fixed 48 kHz input, bounded windows,
// independent attack check, and reject unpitched, non-periodic recordings.
#include "BeatGrid.hpp"
#include "Spectrum.hpp"

namespace studio::playtempo {
constexpr int hz = 100;
constexpr int window = 512;
constexpr int bands = 24;
constexpr int stride = beat::rate / hz;
constexpr int down = 4;
constexpr int hop = stride / down;
constexpr int lookback = 3;
constexpr int first = (window + hop - 1) / hop;
constexpr int lead = first + lookback;

// Build an onset envelope at 10 ms resolution. Select a stable downmix for
// the whole excerpt, falling back to side when the channels cancel in mono.
inline std::vector<float> envelope(const float* pcm, int frames, std::vector<float>* percussion = nullptr) {
    double mid = 0, side = 0;
    for (int i = 0; i < frames; i += 17) {
        float l = pcm[2*i], r = pcm[2*i+1];
        if (!std::isfinite(l) || !std::isfinite(r)) continue;
        mid += (l+r)*(l+r);
        side += (l-r)*(l-r);
    }
    const float sign = mid < .1*side ? -1.f : 1.f;
    constexpr int half = window / 2;
    StereoFFT<window> fft(StereoFFT<window>::Window::PeriodicHann);
    std::array<int, bands+1> edge{1};
    for (int b = 1; b < bands; ++b)
        edge[b] = std::max(edge[b-1]+1, int(std::round(std::pow(half, double(b)/bands))));
    edge[bands] = half + 1;
    std::array<std::array<float, bands>, lookback> history{};
    std::array<float, window*2> samples{};
    std::vector<float> rises;
    rises.reserve(frames / stride);
    if (percussion) percussion->reserve(frames / stride);
    for (int tick = 1; tick <= frames / stride; ++tick) {
        std::memmove(samples.data(), samples.data()+2*hop, 2*(window-hop)*sizeof(float));
        for (int i = window - hop; i < window; ++i) {
            float l = 0, r = 0;
            for (int j = 0; j < down; ++j) {
                l += *pcm++; r += *pcm++;
            }
            const float mono = (l + r*sign) / (2*down);
            samples[2*i] = std::isfinite(mono) ? std::clamp(mono, -4.f, 4.f) : 0.f;
        }
        if (tick < first) continue;
        fft.transform(samples.data());
        auto& old = history[tick % lookback];
        float rise = 0, drums = 0;
        for (int b = 0; b < bands; ++b) {
            float sum = 0;
            for (int k = edge[b]; k < edge[b+1]; ++k) sum += std::sqrt(fft.stereoPower(k));
            const float level = std::log(1.f + 5.f * sum);
            const float increase = std::max(0.f, level - old[b]);
            rise += increase;
            if (edge[b] >= 22 && edge[b] < 107) drums += increase; // ~500–2500 Hz
            old[b] = level;
        }
        if (tick >= lead) {
            rises.push_back(rise);
            if (percussion) percussion->push_back(drums);
        }
    }
    return rises;
}

struct Reading {
    double bpm = 0, strength = 0, focus = 0, ago = 0;
};

// Remove the local noise floor before testing periodicity.
inline std::vector<float> contrast(const float* data, int n) {
    constexpr int radius = hz/2;
    std::vector<float> result(n);
    auto sample = [&](int i) { return data[std::clamp(i, 0, n-1)]; };
    double sum = 0;
    for (int i = -radius; i <= radius; ++i) sum += sample(i);
    for (int i = 0; i < n; ++i) {
        result[i] = std::max(0., data[i] - sum/(2*radius+1));
        sum += double(sample(i+radius+1)) - sample(i-radius);
    }
    return result;
}

// Strength of a pulse train at the best phase of this candidate. Retain the
// phase so the trim editor can offer the same tempo as the player on request.
inline void phase(Reading& r, const std::vector<float>& accents) {
    const double period = 60. * hz / r.bpm;
    const int bins = std::clamp(int(std::round(period * .5)), 8, 128);
    std::array<double, 128> fold{};
    for (int i = 0, n = int(accents.size()); i < n; ++i) {
        double back = std::fmod(n-1-i, period);
        fold[std::min(bins-1, int(back * bins / period))] += accents[i];
    }
    double strongest = 0, total = 0;
    int peak = 0;
    for (int i = 0; i < bins; ++i) {
        double power = fold[i] + .5 * (fold[(i+1)%bins] + fold[(i+bins-1)%bins]);
        total += power;
        if (power > strongest) { strongest = power; peak = i; }
    }
    if (total <= 0.) return;
    double left = fold[(peak+bins-1)%bins], right = fold[(peak+1)%bins];
    double shift = (right-left) / (left + fold[peak] + right);
    r.focus = strongest / total * bins / 2.;
    r.ago = (peak + .5 + shift) / bins * period / hz + .022;
}

inline Reading read(const float* data, int n) {
    if (n < 4*hz - lead + 1) return {};
    auto accents = contrast(data, n);
    double average = std::accumulate(accents.begin(), accents.end(), 0.) / n;
    if (average < .001) return {};
    std::vector<float> centered(n);
    for (int i = 0; i < n; ++i) centered[i] = float(accents[i] - average);
    constexpr int firstLag = 30, lastLag = 100, taps = 6;
    int limit = std::min(n-2, taps*lastLag+2);
    std::vector<double> echo(limit+1);
    for (int lag = 0; lag <= limit; ++lag) {
        // Independent accumulators let the compiler vectorize without
        // requiring fast-math or changing the mixer's floating point rules.
        double sums[4]{};
        for (int j = 0; j < n-lag; ++j)
            sums[j%4] += double(centered[j]) * centered[j+lag];
        echo[lag] = (sums[0]+sums[1]+sums[2]+sums[3])/(n-lag);
    }
    if (echo.front() < 1e-8) return {};

    // A repeating pattern must line up over multiple beats. A single loud
    // snare or the duration of a whole bar should not dominate the reading.
    constexpr int size = 4*(lastLag-firstLag)+1;
    std::array<double, size> fit{};
    for (int i = 0; i < size; ++i) {
        double lag = firstLag + i*.25;
        double product = 1;
        for (int k = 1; k <= taps; ++k)
            product *= std::max(1e-6, beat::at(echo, lag*k) / echo.front());
        fit[i] = std::pow(product, 1./taps);
    }
    std::vector<int> peaks;
    for (int i = 1; i < size-1; ++i)
        if (fit[i] >= fit[i-1] && fit[i] > fit[i+1]) peaks.push_back(i);
    if (peaks.empty()) return {};
    auto count = std::min<size_t>(peaks.size(), 8);
    std::partial_sort(peaks.begin(), peaks.begin()+count, peaks.end(),
        [&](int a, int b) { return fit[a] > fit[b]; });
    std::array<Reading, 8> list{};
    size_t best = 0;
    double high = 0;
    for (size_t j = 0; j < count; ++j) {
        int i = peaks[j];
        double bend = fit[i-1] + fit[i+1] - 2*fit[i];
        double adjust = bend < 0 ? std::clamp(.5*(fit[i-1]-fit[i+1])/bend, -.5,.5) : 0.;
        double bpm = 60.*hz/(firstLag + (i+adjust)*.25);
        double away = std::log2(bpm/135.) / .8;
        double score = fit[i]*std::exp(-.5*away*away);
        if (score > high) { high = score; best = j; }
        list[j] = {bpm, fit[i]};
    }
    auto support = [&](size_t i) {
        auto& candidate = list[i];
        if (candidate.focus == 0) phase(candidate, accents);
        return candidate.strength * candidate.focus;
    };
    for (int pass = 0; pass < 3; ++pass) {
        double top = support(best);
        auto was = best;
        for (size_t i = 0; i < count; ++i) {
            double ratio = list[i].bpm/list[best].bpm;
            if ((std::abs(.75*ratio-1) < .04 || std::abs(ratio/.75-1) < .04) && support(i) > top) {
                best = i;
                break;
            }
        }
        if (best == was) break;
    }
    support(best);
    return list[best];
}

// Several 16-second votes tolerate a quiet intro, a busy fill or a breakdown.
inline Reading consensus(const std::vector<float>& rises) {
    constexpr int width = 16*hz, step = 4*hz;
    int n = int(rises.size());
    auto full = read(rises.data(), n);
    if (n < width + step) return full;
    std::vector<Reading> windows;
    for (int i = 0; i + width <= n; i += step) {
        auto r = read(rises.data()+i, width);
        if (r.strength > 0) windows.push_back(r);
    }
    double weight = 0, pooled = 0;
    for (auto v : windows) {
        double support = 0, sum = 0;
        for (auto w : windows) {
            if (std::abs(w.bpm-v.bpm) > .04*v.bpm) continue;
            support += w.strength;
            sum += w.bpm*w.strength;
        }
        if (support > weight) { weight = support; pooled = sum/support; }
    }
    if (weight <= 0.) return full;
    for (double multiple : {.5, 1., 2.})
        if (std::abs(full.bpm*multiple-pooled) < .04*pooled) return full;
    Reading local{pooled, weight/windows.size()};
    phase(local, contrast(rises.data(), n));
    return local;
}

// Inspired by Stratum DSP 2.2.0's octave test (MIT, assets/licenses/stratum.txt).
// Also test syncopation: a repeated backbeat and double-time subdivisions can
// be strong even when the broad-band envelope mostly follows the whole bar.
inline bool fastPulse(const std::vector<float>& percussion, double bpm) {
    if (bpm < 50 || bpm > 120 || percussion.empty()) return false;
    auto accents = contrast(percussion.data(), int(percussion.size()));
    const int n = int(accents.size());
    double power = std::inner_product(accents.begin(), accents.end(), accents.begin(), 0.)/n;
    if (power < .0001) return false;
    auto periodicity = [&](double beats) {
        double target = 60. * hz * beats / bpm;
        double best = 0;
        for (int lag = int(std::round(target*.98)); lag <= int(std::round(target*1.02)); ++lag) {
            if (lag < 1 || lag >= n/2) continue;
            double dot = std::inner_product(accents.begin(), accents.end()-lag, accents.begin()+lag, 0.);
            best = std::max(best, dot / ((n-lag)*power));
        }
        return best;
    };
    const double beat = periodicity(1.), half = periodicity(.5);
    if (half > .42 && half >= .78*beat) return true;
    return half > .12 && half > 1.17*beat && periodicity(.25) > .235 && periodicity(2.) > .4;
}

inline TempoEstimate analyze(const float* stereo, int64_t frames) {
    if (!stereo || frames < beat::minimumSeconds * beat::rate) return {};
    constexpr int maximum = 64 * beat::rate;
    const int count = int(std::min<int64_t>(frames, maximum));
    const auto offset = std::min<int64_t>((frames-count)/4, 16*beat::rate);
    const auto* start = stereo + offset*2;
    std::vector<float> drums;
    auto r = consensus(envelope(start, count, &drums));
    const int check = std::min(count, 20 * beat::rate);
    const int skip = (count - check)/2;
    auto direct = beat::analyze(start + skip*2, check);
    // A very clear train of attacks also covers tempos outside the spectral
    // prior (60–200). Otherwise the strongest attack may be every other beat.
    bool spectral = r.strength >= .025 && r.focus >= 1.15;
    // Test a second section when one part only exposes the bar. No track
    // names, genre guesses, global doubling or mandatory 90–180 range.
    auto opening = frames > 8 * beat::rate ? beat::analyze(stereo, 8*beat::rate) : direct;
    if (!spectral && direct.bpm > 0 && opening.confidence >= .25 &&
        std::abs(opening.bpm / direct.bpm - 4.) < .04) {
        opening.bpm = 4*direct.bpm;
        opening.phaseFrames = std::fmod(opening.phaseFrames, 60.*beat::rate/opening.bpm);
        return opening;
    }
    bool fastOnset = opening.confidence >= .25 && std::abs(opening.bpm - 2*r.bpm) < .024*r.bpm;
    if (spectral && r.bpm <= 120 && (fastOnset || fastPulse(drums, r.bpm))) {
        r.bpm = fastOnset ? opening.bpm : 2*r.bpm;
        if (fastOnset && std::abs(r.bpm - std::round(r.bpm)) < .22) r.bpm = std::round(r.bpm);
    }
    bool clear = direct.confidence >= .80 || (direct.bpm >= 200 && direct.confidence >= .67);
    if (direct.bpm > 0 && (!spectral || clear ||
                          std::abs(direct.bpm - r.bpm) < .012*r.bpm)) {
        if (fastOnset && std::abs(direct.bpm-r.bpm) < .22) direct.bpm = r.bpm;
        direct.phaseFrames = std::fmod(direct.phaseFrames + offset + skip, 60.*beat::rate/direct.bpm);
        return direct;
    }
    if (!spectral) return {};
    double tempo = r.bpm;
    // Use the higher time resolution of the independent check only when
    // both methods agree on the beat family. Never fold every song into 60–180.
    for (double multiple : {.5, 2., 4.}) {
        double alternative = direct.bpm * multiple;
        if (std::abs(tempo-alternative) < .006*tempo) tempo = alternative;
    }
    if (std::abs(tempo-std::round(tempo)) < .1) tempo = std::round(tempo);
    const double period = 60.*beat::rate/tempo;
    double phase = std::fmod(offset + count/stride * stride - r.ago*beat::rate, period);
    if (phase < 0) phase += period;
    return {tempo, phase, std::clamp(r.strength + .1 * r.focus, 0., 1.)};
}
} // namespace studio::playtempo
