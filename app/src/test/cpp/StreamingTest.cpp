#include "Dsp.hpp"
#include <cassert>
#include <iostream>

using namespace studio;

// Expose another part of the same signal every time the decoder falls behind.
// Reallocating the vector makes stale reader pointers visible under ASan.
int main() {
    constexpr int frames = SR * 5 + 137;
    std::vector<float> signal(frames * 2);
    for (int i = 0; i < frames * 2; ++i) signal[i] = .34f * std::sin(i * .05 + i % 23);
    for (double speed : {.25, .825, 1., 1.35, 2.}) {
        for (bool independent : {false, true}) {
            Params p {};
            p[0] = speed;
            p[2] = independent;
            p[4] = p[32] = 100;
            p[5] = 18;
            p[6] = 1.4;
            p[11] = 4;
            p[12] = 90;
            p[13] = .707;
            p[27] = 1;
            p[28] = 86;
            p[29] = 27;
            p[30] = 15;
            int n = SR / 2;
            std::vector<float> prefix(signal.begin(), signal.begin() + 2 * n);
            Engine live(prefix.data(), n), local(signal.data(), frames);
            live.configure(p, 0, n, false, 192, true, true);
            local.configure(p, 0, frames, false, 192, true);
            std::array<float, 1024> a {}, b {};
            int parts = 1;
            while (!local.finished) {
                if (live.needsInput(512)) {
                    assert(!live.finished && n < frames);
                    auto previous = live.position;
                    n = std::min(frames, n + 11423);
                    prefix.assign(signal.begin(), signal.begin() + 2 * n);
                    live.remap(prefix.data(), n);
                    live.configure(p, 0, n, false, 192, false, n < frames);
                    assert(live.position == previous);
                    ++parts;
                }
                const auto count = local.process(a.data(), 512);
                assert(live.process(b.data(), 512) == count);
                for (int i = 0; i < 2 * count; ++i) assert(std::abs(a[i] - b[i]) < 1e-5f);
            }
            assert(live.finished && parts > 10);
        }
    }
    Params p {};
    p[0] = 1;
    p[4] = p[32] = 100;
    Engine trimmed(signal.data(), frames);
    trimmed.configure(p, SR, 2 * SR, true, 0, true, false);
    std::vector<float> loop(2 * SR * 3);
    assert(!trimmed.needsInput(512));
    assert(trimmed.process(loop.data(), 3 * SR) == 3 * SR);
    for (int i = 0; i < 2 * SR * 3; ++i) assert(loop[i] == signal[2 * SR + i % (2 * SR)]);
    p[78] = 1;
    trimmed.configure(p, 0, frames, true, 0, true, true);
    assert(trimmed.needsInput(512));
    trimmed.configure(p, 0, frames, true, 0, true, false);
    assert(!trimmed.needsInput(512));
    std::cout << "Growing PCM matches full decode at five speeds, linked/independent pitch, FX, trim and reverse OK\n";
}
