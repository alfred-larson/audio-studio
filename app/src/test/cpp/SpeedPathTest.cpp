#include "Dsp.hpp"
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <random>

using namespace studio;

static void near(double a, double b, double error) {
    if (!(std::abs(a - b) <= error)) {
        std::fprintf(stderr, "curve error %.17g vs %.17g delta %.12g\n", a, b, a - b);
        std::abort();
    }
}

static Params pattern(int n, bool hold, double period) {
    Params p {};
    p[0] = p[83] = p[84] = 1.;
    p[4] = p[32] = 100.;
    p[6] = 3.2;
    p[12] = 90.;
    p[13] = .707;
    p[82] = p[87] = 1.;
    p[85] = period;
    p[86] = hold;
    p[88] = n;
    for (int i = 0; i < n; ++i) p[89 + i] = i % 4 == 0 ? 2. : i % 4 == 3 ? 1. : .25;
    return p;
}

static SpeedSweep shape(const Params& p) {
    auto s = SpeedSweep::make(p[82], p[83], p[84], p[85], p[86], SR);
    assert(s.path.build(p.data() + 89, p[88], p[86] > .5, s.mean));
    return s;
}

static void testClock() {
    std::mt19937 rng(65972);
    std::uniform_real_distribution<double> rate(.25, 2.), period(.5, 60.), time(0., SR * 7200.);
    for (int n : {4, 6, 8, 12, 16}) {
        for (int k = 0; k < 500; ++k) {
            auto p = pattern(n, k % 2, k % 5 == 0 ? .5 : period(rng));
            if (k % 3) for (int i = 0; i < n; ++i) p[89 + i] = rate(rng);
            const auto s = shape(p);
            for (int i = 0; i < n; ++i) {
                const double a = p[89 + i], b = p[89 + (i + 1) % n];
                const double x = i * s.period / n;
                near(s.rate(x), a, 1e-12);
                near(s.rate(x - .00001), s.rate(x + .00001), 6e-8);
                for (int j = 0; j < 17; ++j) {
                    const double v = s.rate((i + j / 17.) * s.period / n);
                    assert(v >= std::min(a, b) - 1e-12 && v <= std::max(a, b) + 1e-12);
                }
            }
            near(s.distance(s.period), s.mean * s.period, 1e-8);
            const double t = time(rng);
            const double x = s.distance(t);
            near(s.elapsed(x), t, 1.2e-6);
            const double initial = rate(rng);
            const double join = s.joinSpeed(x, t, initial, 1200);
            near(s.rate(s.elapsed(x + 600. * (initial + join))), join, 2e-7);
            SweepClock clock;
            clock.reset(s, x, x + SR);
            near(clock.speed(), s.rate(t), 1e-8);
            for (int j = 1; j <= 67; ++j) {
                near(clock.advance(), s.distance(t + j), 2e-6);
                near(clock.speed(), s.distance(t + j + .5) - s.distance(t + j - .5), 1.5e-6);
            }
        }
    }
    auto p = pattern(8, false, 1.);
    auto s = shape(p);
    for (double n : {0., 1., 7., 8.5, 17., 1e10, -1.}) {
        assert(!s.path.build(p.data() + 89, n, false, s.mean));
    }
    p[91] = std::nan("");
    assert(!s.path.build(p.data() + 89, 8, false, s.mean));
}

static std::vector<float> render(Engine& engine, int block) {
    std::vector<float> out, scratch(2 * block);
    while (!engine.finished) {
        const int n = engine.process(scratch.data(), block);
        assert(n > 0 || engine.finished);
        out.insert(out.end(), scratch.begin(), scratch.begin() + 2 * n);
        assert(out.size() < SR * 12);
    }
    for (const auto sample : out) assert(std::isfinite(sample) && std::abs(sample) <= 1.f);
    return out;
}

static void testEngine() {
    constexpr int frames = SR + 391, start = 173, end = frames - 71;
    std::vector<float> signal(frames * 2);
    for (int i = 0; i < frames; ++i) {
        signal[2 * i] = .15 * std::sin(i * .025);
        signal[2 * i + 1] = .2 * std::sin(i * .073);
    }
    for (int n : {4, 8, 16}) for (bool reverse : {true, false}) {
        for (bool independent : {true, false}) {
            auto p = pattern(n, reverse, .6234);
            p[78] = reverse;
            p[2] = independent;
            auto s = shape(p);
            Engine engine(signal.data(), frames);
            engine.configure(p, start, end, false, 0, true);
            auto scratch = render(engine, 1024);
            auto expected = int(std::ceil(s.elapsed(end - start) - 1e-7));
            assert(int(scratch.size()) == expected * 2);
            engine.seek(start);
            assert(render(engine, 113) == scratch);
            for (int x : {start + 13, start + SR / 4, end - 8123}) {
                engine.seek(x);
                assert(engine.process(scratch.data(), 71) == 71);
                near(engine.position, start + s.distance(s.elapsed(x - start) + 71), 2e-7);
            }
            engine.seek(start + 811);
            double last = engine.position;
            for (int i = 0; i < 80; ++i) {
                p[89 + i % n] = i % 3 ? .94 : 1.32;
                engine.configure(p, start, end, false, 0, false);
                for (int j = 0; j < 100; ++j) {
                    assert(engine.process(scratch.data(), 1) == 1);
                    const double delta = engine.position - last;
                    assert(delta >= .25 - 1e-7 && delta <= 2. + 1e-7);
                    last = engine.position;
                }
            }
            assert(engine.process(scratch.data(), 2000) == 2000);
            assert(engine.position > last);
        }
    }
}

int main() {
    testClock();
    testEngine();
    std::puts("Speed path: 2500 clocks, 5 grids, monotone joins, live redraws, render, block size, reverse, seek and pitch OK");
}
