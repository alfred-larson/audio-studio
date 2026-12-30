#include "Dsp.hpp"
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <random>
#include <iostream>

using namespace studio;

static void closeEnough(double a, double b, double error) {
    if (!(std::abs(a - b) <= error)) {
        std::fprintf(stderr, "Expected %.16g, got %.16g (delta %.12g)\n", b, a, a - b);
        std::abort();
    }
}

static Params basic(double a, double b, double t, bool hold = false) {
    Params p {};
    p[0] = 1.;
    p[4] = p[32] = 100;
    p[6] = 3.2;
    p[12] = 90.;
    p[13] = .707;
    p[82] = 1.;
    p[83] = a;
    p[84] = b;
    p[85] = t;
    p[86] = hold;
    return p;
}

static SpeedSweep curve(const Params& p) {
    return SpeedSweep::make(p[82], p[83], p[84], p[85], p[86], SR);
}

static void verifyClock() {
    std::mt19937 rng(35106);
    std::uniform_real_distribution<double> rate(.25, 2.), period(.5, 60.), time(0., SR * 7200.);
    for (int i = 0; i < 2500; ++i) {
        const auto m = SpeedSweep::make(1., rate(rng), rate(rng), period(rng), i % 2, SR);
        const double t = time(rng);
        const double x = m.distance(t);
        closeEnough(m.elapsed(x), t, 3e-7);
        SweepClock clock;
        clock.reset(m, x, x + SR);
        closeEnough(clock.time, t, 3e-7);
        closeEnough(clock.speed(), m.distance(t + .5) - m.distance(t - .5), 1.1e-6);
        for (int k = 1; k < 30; k++) closeEnough(clock.advance(), m.distance(t + k), 6e-7);
    }

    for (bool flat : {false, true}) {
        for (auto p : {basic(.25, 2, .5, flat), basic(2, .25, 60., flat), basic(.825, 1.25, 5.3, flat), basic(1., 1., 1., flat)}) {
            SweepClock clock;
            const auto m = curve(p);
            clock.reset(m, 0., 1e8);
            for (int i = 0; i <= 2 * static_cast<int>(m.period); ++i) {
                if (i % static_cast<int>(m.period) == 0) closeEnough(clock.speed(), p[83], 1e-10);
                if (i % static_cast<int>(m.period) == int(m.period / 2)) closeEnough(clock.speed(), p[84], 1e-10);
                assert(clock.speed() >= .25 - 1e-10 && clock.speed() <= 2. + 1e-10);
                const auto x = clock.advance();
                if (i % 423 == 0) closeEnough(x, m.distance(i + 1), 6e-8);
            }
        }
    }
}

static int render(Engine& engine, int block, std::vector<float>& audio) {
    std::vector<float> work(block * 2);
    audio.clear();
    while (!engine.finished) {
        const int n = engine.process(work.data(), block);
        assert(n > 0 || engine.finished);
        audio.insert(audio.end(), work.begin(), work.begin() + n * 2);
        assert(audio.size() < 24 * SR);
    }
    for (float v : audio) assert(std::isfinite(v) && std::abs(v) <= 1.f);
    return static_cast<int>(audio.size() / 2);
}

static void verifyRender() {
    constexpr int frames = 2 * SR + 47;
    constexpr int start = 471, end = frames - 71;
    std::vector<float> pcm(2 * frames);
    for (int i = 0; i < frames; ++i) {
        pcm[i * 2] = .25 * std::sin(i * .05);
        pcm[i * 2 + 1] = .25 * std::cos(i * .07);
    }
    std::vector<float> audio, other;
    for (bool reverse : {true, false}) {
        for (int algorithm : {0, 1, 2}) {
            for (bool linked : {true, false}) {
                auto p = basic(reverse ? 2. : .25, reverse ? .25 : 1.89, .7, algorithm % 2);
                p[78] = reverse;
                p[2] = !linked;
                p[3] = algorithm;
                auto m = curve(p);
                Engine a(pcm.data(), frames);
                a.configure(p, start, end, false, 84, true);
                const auto expected = static_cast<int>(std::ceil(m.elapsed(end - start) - 1e-7)) + 84;
                assert(render(a, 1024, audio) == expected);
                a.seek(start);
                assert(render(a, 67, other) == expected);
                assert(audio == other);
                for (int frame : {start + 1, start + SR / 2, start + SR, end - 1}) {
                    a.seek(frame);
                    const double time = m.elapsed(frame - start);
                    const int count = std::min(271, int(std::ceil(m.elapsed(end - start) - time - 1e-7)));
                    assert(a.process(other.data(), count) == count);
                    closeEnough(a.position, start + m.distance(time + count), 1e-6);
                }
                // A short crop must repeat sample-exactly for all reader algorithms.
                a.configure(p, start, end, true, 0, true);
                a.seek(start);
                const int pass = expected - 84;
                other.resize(6 * pass);
                assert(a.process(other.data(), 3 * pass) == pass * 3);
                for (int i = 0; i < 6 * pass; ++i) assert(other[i] == audio[i % (2 * pass)]);
            }
        }
    }

    // Re-map the input repeatedly while the phase and the filters keep running.
    auto p = basic(.5, 1.5, 1.25, true);
    for (bool independent : {true, false}) {
        p[2] = independent;
        Engine original(pcm.data(), frames);
        original.configure(p, 0, frames, false, 0, true);
        int n = SR / 2;
        Engine stream(pcm.data(), n);
        stream.configure(p, 0, n, false, 0, true, true);
        std::array<float, 1024> a {}, b {};
        while (!original.finished) {
            if (stream.needsInput(512)) {
                n = std::min(frames, n + 7241);
                stream.remap(pcm.data(), n);
                stream.configure(p, 0, n, false, 0, false, n < frames);
            }
            const auto count = original.process(a.data(), 512);
            assert(stream.process(b.data(), 512) == count);
            for (int i = 0; i < count * 2; ++i) closeEnough(b[i], a[i], 1e-6);
        }
    }

    // No jump or backward step on a live rate, shape or bypass change.
    Engine live(pcm.data(), frames);
    p = basic(.25, 2., .5);
    p[82] = 0.;
    live.configure(p, 0, frames, false, 0, true);
    std::array<float, 2> work {};
    double prior = 1.;
    for (int i = 0; i < 41000; ++i) {
        if (i % 2307 == 0) {
            std::swap(p[83], p[84]);
            p[82] = (i / 2307) % 3 != 1;
            p[85] = .5 + i * .00005;
            p[86] = i % 2;
            live.configure(p, 0, frames, false, 0, false);
        }
        const auto before = live.position;
        assert(live.process(work.data(), 1) == 1);
        const double speed = live.position - before;
        assert(speed >= .24999 && speed <= 2.00001);
        assert(std::abs(speed - prior) < .003);
        prior = speed;
    }
}

int main() {
    verifyClock();
    verifyRender();
    std::cout << "Sweep clock, speed extrema, seek, loop, live edits, streaming and render length OK\n";
}
