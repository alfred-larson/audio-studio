#include "AudioOutput.hpp"
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <random>
#include <vector>

using namespace studio;

static Params clean(double rate = 1.) {
    Params p {};
    p[0] = rate;
    p[4] = p[32] = 100.;
    return p;
}

static std::vector<float> signal(int n, int phase) {
    std::vector<float> input(n * 2);
    for (int j = 0; j < n; ++j) {
        input[j * 2] = .25f * std::sin((j + phase) * .17f);
        input[j * 2 + 1] = .40f * std::cos((j - phase) * .12f);
    }
    return input;
}

static void stream(int startAt, int overlap, int burst, bool cancel) {
    const int first = 16189, second = 14013;
    auto left = signal(first, 9);
    auto right = signal(second, 2);
    Engine old(left.data(), first), fresh(right.data(), second);
    old.configure(clean(), 0, first, false, 0, true);
    fresh.configure(clean(), 0, second, false, 0, true);
    OutputCallback q;
    q.readCounter = q.writeCounter = UINT32_MAX - 2;
    std::vector<float> samples(burst * 2);
    int emitted = 0;
    int blend = 0;
    int lead = first;
    bool joined = false;
    bool interrupted = false;
    while (true) {
        if (!joined && emitted >= startAt) {
            blend = std::min(overlap, static_cast<int>(old.musicRemaining()));
            lead = first - blend;
            q.follow(old, overlap);
            assert(q.position() == 0);
            joined = true;
        }
        auto& next = joined ? fresh : old;
        while (!q.eof && q.fill(next, 8)) {}
        if (cancel && joined && !interrupted) {
            constexpr int jump = 1001;
            fresh.seek(jump);
            q.invalidate(jump);
            assert(!q.join.active());
            assert(q.fill(fresh, 8));
            lead = -jump;
            emitted = 0;
            blend = 0;
            interrupted = true;
        }
        const int take = std::min(burst, lead + second - emitted);
        if (take <= 0) break;
        q.onAudioReady(nullptr, samples.data(), take);
        for (int i = 0; i < take; ++i) {
            int t = emitted + i;
            for (int ch = 0; ch < 2; ++ch) {
                double expected;
                if (t < lead) expected = left[t * 2 + ch];
                else if (t >= lead + blend) expected = right[(t - lead) * 2 + ch];
                else {
                    const double f = blend <= 1 ? 1. : double(t - lead) / (blend - 1);
                    const double w = (3. - 2. * f) * f * f;
                    expected = left[t * 2 + ch] * (1. - w) + right[(t - lead) * 2 + ch] * w;
                }
                if (std::abs(samples[i * 2 + ch] - expected) > 2e-6) {
                    std::fprintf(stderr, "mismatch at %d expected %.8f heard %.8f, burst=%d overlap=%d start=%d\n",
                        t, expected, samples[i * 2 + ch], burst, overlap, startAt);
                    std::abort();
                }
            }
        }
        emitted += take;
        if (joined && emitted <= lead) assert(q.position() == 0);
        if (joined && emitted > lead) assert(q.position() <= emitted - lead);
        assert(q.underruns == 0);
    }
    assert(q.eof && q.queued() == 0 && !q.join.active());
    assert(q.position() == second);
}

static int render(Engine& engine, std::vector<float>& audio) {
    std::array<float, 1024> block {};
    int n = 0;
    while (const int read = engine.process(block.data(), 512)) {
        audio.insert(audio.end(), block.begin(), block.begin() + read * 2);
        n += read;
        assert(n < 10 * SR);
    }
    return n;
}

static void clock(Params settings, int extra) {
    constexpr int n = 63311;
    auto input = signal(n, 1253);
    std::vector<float> reference;
    Engine old(input.data(), n), next(input.data(), n);
    old.configure(settings, 739, n - 8911, false, extra, true);
    old.seek(13332);
    const int expected = old.musicRemaining();
    const int actual = render(old, reference);
    assert(expected + extra == actual);
    next.configure(clean(), 44, n, false, 0, true);
    const int second = render(next, reference);
    old.seek(13332);
    next.seek(44);
    OutputJoin join;
    join.begin(old, 0);
    std::vector<float> result(reference.size() + 1800);
    int total = 0;
    while (const int count = join.render(next, result.data() + total * 2, 897)) {
        total += count;
        assert(total <= actual + second);
    }
    assert(total == actual + second && !join.active());
    assert(std::equal(reference.begin(), reference.end(), result.begin()));
}

int main() {
    for (int burst : {128, 192, 257, 512, 889}) {
        for (int overlap : {0, 1, 257, 6000, 30000}) {
            stream(2100, overlap, burst, false);
            stream(10171, overlap, burst, false);
            stream(14240, overlap, burst, false);
            stream(2100, overlap, burst, true);
        }
    }
    for (double rate : {.25, .71, 1., 1.41, 2.}) clock(clean(rate), 0);
    auto p = clean();
    p[82] = 1.; p[83] = .41; p[84] = 1.6; p[85] = .54;
    clock(p, 0);
    p[86] = 1.; clock(p, 735);
    p[87] = 1.; p[88] = 4;
    p[89] = .3; p[90] = 1.95; p[91] = .62; p[92] = 1.11;
    clock(p, 0);
    std::puts("100 Oboe transitions across partial slots, ring wrap, seek, gapless DSP tails and 8 clocks OK");
}
