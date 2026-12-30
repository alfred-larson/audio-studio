#include "BeatGrid.hpp"
#include "PlaybackTempo.hpp"

#include <cassert>
#include <cmath>
#include <iostream>
#include <random>
#include <vector>

using studio::beat::analyze;
using studio::beat::rate;

namespace {
using Samples = std::vector<float>;

void impulse(Samples& data, double seconds, float gain, bool opposite, bool bright = false) {
    auto from = static_cast<int>(std::llround(seconds * rate));
    int n = static_cast<int>(data.size() / 2);
    for (int j = 0; j < rate / 15 && j + from < n; ++j) {
        if (j + from < 0) continue;
        double t = j / static_cast<double>(rate);
        double value = gain * std::sin((bright ? 4650. : 108.) * t * 6.28318530718)
            * std::exp(-(bright ? 190. : 62.) * t);
        data[(j + from) * 2] += static_cast<float>(value);
        data[(j + from) * 2 + 1] += static_cast<float>(value * (opposite ? -1. : .8));
    }
}

Samples clicks(double bpm, double phase, double duration, int pattern) {
    Samples audio(static_cast<int>(std::round(2 * rate * duration)), 0.f);
    std::mt19937 rng(1739u);
    std::uniform_real_distribution<double> jitter(-.003, .003);
    for (int i = 0;; ++i) {
        double seconds = phase + i * (60. / bpm);
        if (seconds >= duration) break;
        if (pattern == 2 && i % 7 == 4) continue;
        auto at = seconds + (pattern >= 2 ? jitter(rng) : 0.);
        float gain = pattern == 0 ? .7f : (i % 4 == 0 ? .8f : .45f);
        impulse(audio, at, gain, pattern == 1, pattern == 4);
        if (pattern == 3) impulse(audio, at + 30. / bpm, .1f, false, true);
    }
    if (pattern >= 2) {
        std::uniform_real_distribution<float> noise(-.018f, .018f);
        for (auto& sample : audio) sample += noise(rng);
    }
    return audio;
}

double phaseError(double bpm, double start, const studio::TempoEstimate& grid) {
    if (grid.bpm <= 0.) return 1.;
    return std::abs(std::remainder(grid.phaseFrames / rate - start, 60. / bpm));
}
}

int main() {
    int passed = 0;
    int total = 0;
    for (int shape = 0; shape <= 4; ++shape) {
        for (double bpm : {51., 60., 72., 85., 92.5, 107., 120., 128., 137., 161., 174., 188., 206., 225., 239.}) {
            double phase = .023 + (total % 11) * .028;
            auto data = clicks(bpm, phase, 18., shape);
            auto result = analyze(data.data(), data.size() / 2);
            auto automatic = studio::playtempo::analyze(data.data(), data.size() / 2);
            assert(std::abs(automatic.bpm - bpm) < .24 && phaseError(bpm, phase, automatic) < .016);
            double diff = phaseError(bpm, phase, result);
            ++total;
            if (std::abs(result.bpm - bpm) < .24 && diff < .016 && result.confidence > .24) ++passed;
            else std::cout << "miss " << shape << " " << bpm << " -> " << result.bpm << " phase error " << diff
                           << " conf " << result.confidence << std::endl;
        }
    }
    std::cout << passed << "/" << total << " correct" << std::endl;
    Samples quiet(rate * 24);
    assert(analyze(quiet.data(), rate * 12).bpm == 0.);
    assert(analyze(nullptr, rate * 12).bpm == 0.);
    auto tiny = clicks(220., 0, 3.8, 0);
    assert(analyze(tiny.data(), tiny.size() / 2).bpm == 0.);
    quiet[25] = NAN;
    quiet[26] = INFINITY;
    assert(analyze(quiet.data(), rate * 12).bpm == 0.);
    for (size_t i = 0; i < quiet.size(); ++i) quiet[i] = static_cast<float>(.2 * std::sin(.02533 * i));
    assert(analyze(quiet.data(), rate * 12).bpm == 0.);
    std::mt19937 rng(14u);
    std::uniform_real_distribution<float> noise(-.18f,.18f);
    for (auto& x : quiet) x = noise(rng);
    assert(analyze(quiet.data(), rate * 12).bpm == 0.);
    auto longFile = clicks(137., .163, 140., 2);
    auto result = analyze(longFile.data(), longFile.size() / 2);
    std::cout << "long " << result.bpm << " phase error " << phaseError(137., .163, result) << std::endl;
    assert(std::abs(result.bpm - 137.) < .1 && phaseError(137., .163, result) < .015);
    assert(passed == total);
    std::cout << "Tempo, beat phase, dropouts, jitter, weak interleaved clicks, noise and antiphase stereo OK" << std::endl;
}
