#include "OutputFade.hpp"
#include <cassert>
#include <array>
#include <cmath>
#include <cstdio>
#include <limits>
#include <random>
#include <algorithm>

int main() {
    studio::OutputFade output;
    std::array<float, 4096> samples {};
    std::mt19937 rng(30867);
    auto run = [&](int count, float from, float to) {
        assert(count > 0 && count <= 2048);
        for (int i = 0; i < count; ++i) {
            samples[2*i] = 1.f;
            samples[2*i+1] = -.25f;
        }
        output.apply(samples.data(), count);
        float previous = from;
        for (int i = 0; i < count; ++i) {
            const float x = samples[2*i];
            assert(x >= 0.f && x <= 1.f);
            assert(samples[2*i+1] == x * -.25f);
            assert(std::abs(x - previous) < .001f);
            if (to < from) assert(x <= previous + .00004f);
            else assert(x >= previous - .00004f);
            previous = x;
        }
        assert(previous == output.gain());
        if (count >= 1200) assert(previous == to);
    };
    run(2048, 1.f, 1.f);
    output.set(0.f);
    run(1200, 1.f, 0.f);
    run(1243, 0.f, 0.f);
    output.set(4.f);
    run(1733, 0.f, 1.f);
    output.set(std::numeric_limits<float>::quiet_NaN());
    run(1220, 1.f, 1.f);
    for (int i = 0; i < 25000; ++i) {
        const float begin = output.gain();
        const float target = static_cast<float>(rng() % 1001) / 1000.f;
        output.set(target);
        run(static_cast<int>(1 + rng() % 2048), begin, target);
    }
    studio::OutputFade quietStart;
    quietStart.set(.25f);
    samples.fill(1.f);
    quietStart.apply(samples.data(), 16);
    assert(samples[0] == .25f && samples[31] == .25f && samples[32] == 1.f);
    std::puts("Output fade: unity bypass, stereo ramps, 25000 target changes, quiet reconnection OK");
}
