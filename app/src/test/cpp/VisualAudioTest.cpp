// Host regression test. Compile with -std=c++17 -O2 -pthread -Iapp/src/main/cpp.
#include "Dsp.hpp"
#include "VisualAudio.hpp"
#include <cassert>
#include <iostream>
#include <thread>

using namespace studio;
using Levels = ButterchurnLevels::Output;

static void checkLevels(const Levels& levels) {
    for (size_t i = 0; i < levels.size(); ++i) {
        assert(std::isfinite(levels[i]));
        assert(levels[i] >= (i == 4 ? -1.f : 0.f) && levels[i] <= 1.00001f);
    }
}

static Levels measure(float frequency, int gain = 100, int pan = 0, bool inverted = false) {
    constexpr int frames = SR;
    std::vector<float> source(frames * 2);
    for (int i = 0; i < frames; ++i) {
        source[2 * i] = .45f * std::sin(i * TAU * frequency / SR);
        source[2 * i + 1] = source[2 * i] * (inverted ? -1.f : 1.f);
    }
    Engine engine(source.data(), frames);
    Params parameters {};
    parameters[0] = 1.;
    parameters[4] = gain;
    parameters[6] = 3.2;
    parameters[12] = 90.;
    parameters[13] = .707;
    parameters[32] = 100.;
    parameters[33] = pan;
    engine.configure(parameters, 0, frames, false, 0, true);
    VisualTap tap;
    ButterchurnLevels analyzer;
    Levels levels {};
    tap.enable(true);
    unsigned updates = 0;
    std::array<float, 192 * 2> pcm {};
    while (engine.process(pcm.data(), 192)) {
        auto copy = pcm;
        tap.push(pcm.data(), 192);
        assert(pcm == copy);
        if (analyzer.read(tap, levels)) {
            checkLevels(levels);
            assert(!analyzer.read(tap, levels));
            ++updates;
        }
    }
    assert(updates == 125);
    return levels;
}

static void previewAndReset() {
    VisualTap tap;
    ButterchurnLevels analyzer;
    Levels levels {};
    std::array<int16_t, 4096> pcm {};
    for (int rate : {8000, 44100, 48000, 96000}) {
        tap.enable(true);
        for (size_t i = 0; i < pcm.size(); ++i) {
            pcm[i] = static_cast<int16_t>(16000. * std::sin(i * TAU * 1100. / rate));
        }
        for (int i = 0; i < 10; ++i) {
            tap.pushPreview(pcm.data(), pcm.size(), 1, rate);
            assert(analyzer.read(tap, levels));
            checkLevels(levels);
            assert(levels[1] > .25f && levels[3] > .5f);
            assert(levels[4] == 0.f && levels[5] == 0.f);
        }
        tap.pushPreview(pcm.data(), pcm.size() / 2, 2, rate);
        tap.clear();
        assert(!analyzer.read(tap, levels));
        tap.enable(false);
        tap.pushPreview(pcm.data(), pcm.size() / 2, 2, rate);
        assert(!analyzer.read(tap, levels));
    }
}

static void bassAttacks(int block) {
    VisualTap tap;
    ButterchurnLevels analyzer;
    Levels levels {};
    tap.enable(true);
    std::vector<float> pcm(block * 2);
    for (int k = 0; k < 4; ++k) {
        float peak = 0.f;
        for (int frame = 0; frame < SR / 2; frame += block) {
            const float kick = k == 3 ? 0.f : .41f * std::exp(-frame / (.063f * SR));
            for (int i = 0; i < block; ++i) {
                const float t = (frame + i) * TAU / SR;
                pcm[2 * i] = pcm[2 * i + 1] = (.055f + kick) * std::sin(83.f * t)
                    + .12f * std::sin(930.f * t);
            }
            tap.push(pcm.data(), block);
            assert(analyzer.read(tap, levels));
            if (frame < SR / 30) peak = std::max(peak, levels[6]);
            checkLevels(levels);
        }
        assert(k == 3 ? peak < .15f : peak > .85f);
        assert(levels[6] < .1f);
    }
    tap.clear();
    std::fill(pcm.begin(), pcm.end(), 0.f);
    tap.push(pcm.data(), block);
    assert(analyzer.read(tap, levels) && levels == Levels{});
}

static void concurrentSnapshots() {
    VisualTap tap;
    tap.enable(true);
    std::atomic<bool> done {false};
    std::thread producer([&] {
        std::array<float, 384> pcm {};
        for (int i = 0; i < 50000; ++i) {
            if (i % 500 == 0) tap.clear();
            pcm.fill((i & 1) ? .6f : -.6f);
            tap.push(pcm.data(), 192);
        }
        done = true;
    });
    VisualTap::Window window {};
    int rate;
    float elapsed;
    uint32_t generation;
    do {
        if (tap.snapshot(window, rate, generation, elapsed)) {
            assert(rate == SR && elapsed > 0.f);
            for (int i = 0; i < VisualTap::N; ++i) assert(window[2 * i] == window[2 * i + 1]);
        }
    } while (!done);
    producer.join();
}

static void playbackEffects() {
    std::array<float, 192 * 2> pcm {};
    for (int i = 0; i < 192; ++i) {
        pcm[2 * i] = i / 256.f;
        pcm[2 * i + 1] = -i / 512.f;
    }
    Params p {};
    p[0] = 1.;
    p[4] = p[32] = 100.;
    p[6] = 3.2;
    p[12] = 90.;
    p[13] = .707;
    Engine engine(pcm.data(), 192);
    std::array<float, 96 * 2> out {};
    p[78] = p[79] = 1.;
    engine.configure(p, 40, 100, true, 0, true);
    assert(engine.process(out.data(), 96) == 96);
    for (int i = 0; i < 96; ++i) {
        const int frame = 99 - i % 60;
        assert(out[2 * i] == pcm[2 * frame + 1] && out[2 * i + 1] == pcm[2 * frame]);
    }
    engine.seek(57);
    assert(engine.process(out.data(), 1) == 1 && out[0] == pcm[2 * 82 + 1]);
    p[78] = p[79] = 0.;
    p[80] = 100.;
    engine.configure(p, 0, 192, false, 0, true);
    engine.seek(72);
    assert(engine.process(out.data(), 1) == 1 && out[0] > pcm[72 * 2] * 2);
    p[80] = 0.;
    p[81] = 100.;
    engine.configure(p, 0, 192, false, 0, true);
    engine.seek(72);
    assert(engine.process(out.data(), 96) == 96);
    for (int i = 0; i < 96; ++i) {
        assert(out[i * 2] == out[(i / 24 * 24) * 2]);
        assert(std::abs(out[i * 2] * 3 - std::round(out[i * 2] * 3)) < 1e-6);
    }
}

int main() {
    const auto bass = measure(94);
    const auto mid = measure(1200);
    const auto treble = measure(7500);
    assert(bass[0] > .3f && bass[1] < .05f && bass[2] < .05f);
    assert(mid[1] > .3f && mid[0] < .05f && mid[2] < .05f);
    assert(treble[2] > .3f && treble[1] < .05f && treble[0] < .05f);
    assert(measure(94, 0) == Levels{});
    assert(measure(94, 10)[3] < bass[3] * .5f);
    assert(measure(94, 100, -100)[4] < -.99f);
    assert(measure(94, 100, 100)[4] > .99f);
    const auto side = measure(94, 100, 0, true);
    assert(side[5] > .99f && side[0] > .3f);
    assert(bass[5] == 0.f && bass[4] == 0.f);
    assert(bass[6] < .02f && mid[6] < .02f && treble[6] < .02f);
    for (int block : {400, 800, 1000}) bassAttacks(block);
    previewAndReset();
    concurrentSnapshots();
    playbackEffects();
    std::cout << "Post-DSP bands, attacks, stereo, preview PCM, resets, concurrent snapshots and playback effects OK\n";
}
