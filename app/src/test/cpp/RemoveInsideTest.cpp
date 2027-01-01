#include "Dsp.hpp"
#include <cassert>
#include <iostream>
#include <memory>

using namespace studio;

// A virtual cut must be indistinguishable from actually joining the two
// retained PCM spans before processing, even at fractional sample positions.
static void compare(Engine& edit, Engine& reference, int blocks = 1000) {
    std::array<float, 514> a {}, b {};
    for (int i = 0; i < blocks && !reference.finished; ++i) {
        int n = reference.process(a.data(), 257);
        assert(n > 0 || reference.finished);
        assert(edit.process(b.data(), 257) == n);
        for (int k = 0; k < n * 2; ++k) {
            if (a[k] != b[k]) std::cerr << "position " << edit.position << " at " << k
                << " got " << a[k] << " expected " << b[k] << '\n';
            assert(a[k] == b[k]);
        }
        assert(edit.position == reference.position);
        assert(edit.finished == reference.finished);
    }
    if (blocks == 1000) assert(reference.finished);
}

int main() {
    constexpr int n = 18983;
    std::vector<float> signal(n * 2);
    for (int k = 0; k < n; ++k) {
        signal[k * 2] = .25f * std::sin(k * .007 + (k % 9) * .3);
        signal[k * 2 + 1] = .21f * std::cos(k * .042);
    }
    Params p {};
    p[0] = 1;
    p[4] = p[32] = 100;
    for (auto [a, b] : {std::pair{0, 5111}, {15001, n}, {7301, 10722},
                        {9021, 9022}, {100, 100}, {1, n - 239}}) {
        auto source = signal, joined = signal;
        std::fill(source.begin() + 2 * a, source.begin() + 2 * b, 7.f);
        joined.erase(joined.begin() + 2 * a, joined.begin() + 2 * b);
        const int length = n - (b - a);
        auto edit = std::make_unique<Engine>(source.data(), n);
        auto reference = std::make_unique<Engine>(joined.data(), length);
        for (int algo = 0; algo < 3; ++algo) for (bool reverse : {false, true}) {
            for (int mode = 0; mode < 4; ++mode) {
                Params fx = p;
                fx[0] = mode == 0 ? 1 : mode == 1 ? 1.573 : .873;
                fx[1] = 4;
                fx[2] = mode == 2;
                fx[3] = algo;
                fx[78] = reverse;
                if (mode == 3) {
                    fx[5] = 18;
                    fx[6] = 1.4;
                    fx[27] = 1;
                    fx[28] = 86;
                    fx[29] = 27;
                    fx[30] = 15;
                    fx[82] = 1;
                    fx[83] = .67;
                    fx[84] = 1.56;
                    fx[85] = .5;
                }
                edit->configure(fx, 0, length, false, 172, true, false, a, b - a);
                reference->configure(fx, 0, length, false, 172, true);
                edit->seek(0);
                reference->seek(0);
                compare(*edit, *reference);
                for (int offset : {-16, -1, 0, 1, 8}) {
                    int at = (reverse ? length - a : a) + offset;
                    edit->seek(at);
                    reference->seek(at);
                    compare(*edit, *reference, 1);
                }
            }
        }
        edit->configure(p, 0, length, true, 0, true, false, a, b - a);
        reference->configure(p, 0, length, true, 0, true);
        edit->seek(0);
        reference->seek(0);
        compare(*edit, *reference, 150);
    }
    // The source grows and moves, then the cut is moved without changing length.
    constexpr int skip = 2461;
    std::vector<float> partial(signal.begin(), signal.begin() + 23000);
    auto edit = std::make_unique<Engine>(partial.data(), partial.size() / 2);
    edit->configure(p, 0, partial.size() / 2 - skip, false, 0, true, true, 1729, skip);
    std::array<float, 1024> scratch {};
    assert(edit->process(scratch.data(), 512) == 512);
    edit->remap(signal.data(), n);
    for (int join : {1729, 8991, 3837}) {
        auto joined = signal;
        joined.erase(joined.begin() + 2 * join, joined.begin() + 2 * (join + skip));
        auto reference = std::make_unique<Engine>(joined.data(), n - skip);
        reference->configure(p, 0, n - skip, false, 0, true);
        edit->configure(p, 0, n - skip, false, 0, false, false, join, skip);
        if (join == 1729) assert(edit->position == 512);
        else edit->seek(0);
        reference->seek(edit->position);
        compare(*edit, *reference);
    }
    std::cout << "Interior cut matches physically spliced stereo PCM, including seek, stretch, loop and reverse\n";
}
