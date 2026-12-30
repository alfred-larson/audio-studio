// Host regression test. Use -std=c++17 -O2 -pthread, the app's cpp and Oboe include paths.
#include "AudioOutput.hpp"
#include <cassert>
#include <chrono>
#include <iostream>
#include <thread>

using namespace studio;

static void callbackTiming() {
    std::vector<float> pcm(SR * 2, .25f);
    std::fill(pcm.begin() + SR, pcm.end(), -.5f);
    Params p {};
    p[0] = 1.;
    p[4] = p[32] = 100.;
    Engine engine(pcm.data(), SR);
    engine.configure(p, 0, SR, false, 0, true);
    OutputCallback q;
    std::array<float, 384> played {};
    std::array<float, 1152 * 2> scope {};
    spectrumTap.enabled = true;
    spectrumTap.clear();
    assert(q.fill(engine, 8));
    // No prebuffered sound may reach the scope before the first callback.
    assert(!spectrumTap.snapshot(scope.data(), 1152));
    q.onAudioReady(nullptr, played.data(), 192);
    assert(spectrumTap.snapshot(scope.data(), 1152));
    for (int i = 0; i < 1152 * 2; ++i) assert(scope[i] == (i < 960 * 2 ? 0.f : .25f));
    q.invalidate(SR / 2);
    engine.seek(SR / 2);
    spectrumTap.clear();
    assert(q.fill(engine, 8));
    for (int i = 0; i < 6; ++i) q.onAudioReady(nullptr, played.data(), 192);
    assert(spectrumTap.snapshot(scope.data(), 1152));
    for (float sample : scope) assert(sample == -.5f);
    assert(q.underruns == 0);
    spectrumTap.enabled = false;
}

static void concurrentSnapshots() {
    SpectrumTap tap;
    tap.enabled = true;
    std::atomic<bool> done {false};
    std::thread writer([&] {
        std::array<float, 384> pcm {};
        int sequence = 0;
        for (int i = 0; i < 10000; ++i) {
            for (int j = 0; j < 192; ++j) {
                pcm[2 * j] = static_cast<float>(++sequence);
                pcm[2 * j + 1] = -pcm[2 * j];
            }
            tap.push(pcm.data(), 192);
        }
        done = true;
    });
    std::array<float, 4800 * 2> window {};
    do {
        if (!tap.snapshot(window.data(), 4800)) continue;
        for (int k = 0; k < 4800; ++k) {
            assert(window[k * 2] == -window[k * 2 + 1]);
            if (k > 0 && window[k * 2] != 0.f) assert(window[k * 2] == window[k * 2 - 2] + 1);
        }
    } while (!done);
    writer.join();
    assert(tap.snapshot(window.data(), 4800) && window[9598] == 1920000.f);
    tap.clear();
    assert(!tap.snapshot(window.data(), 4800));
}

static void fullRateSpectrum() {
    spectrumTap.enabled = true;
    spectrumTap.clear();
    std::array<float, 800> data {};
    std::array<float, 384> levels {};
    auto& analyzer = spectrumAnalyzer();
    auto begin = std::chrono::steady_clock::now();
    for (int tick = 0; tick < 240; ++tick) {
        for (int j = 0; j < 400; ++j) {
            float t = float(tick * 400 + j) / SR;
            data[j * 2] = .4f * std::sin(2 * M_PI * 100 * t);
            data[j * 2 + 1] = .4f * std::sin(2 * M_PI * 5000 * t);
        }
        spectrumTap.push(data.data(), 400);
        assert(analyzer.analyze(levels.data(), levels.size()));
        if (tick >= 22) {
            for (float v : levels) assert(std::isfinite(v));
            assert(levels[89] > -12.f && levels[306] > -12.f && levels[200] < -45.f);
        }
    }
    const auto us = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - begin);
    std::cout << "Post-output taps, wrap, stereo, reset, 240 dual FFT frames OK (" << us.count() / 240 << " us/frame on host)\n";
}

int main() {
    callbackTiming();
    concurrentSnapshots();
    fullRateSpectrum();
}
