#include "AudioOutput.hpp"
#include <cassert>
#include <iostream>

using namespace studio;

// Compare the PCM actually delivered in irregular hardware reads against
// untouched playback. The edits alternate between both sides of the cursor.
static void continuous(const std::vector<float>& audio, bool reverse, bool pitch) {
    const int n = static_cast<int>(audio.size() / 2);
    Params p {};
    p[0] = pitch ? .875 : 1.375;
    p[1] = 4;
    p[2] = pitch;
    p[4] = p[32] = 100;
    p[5] = 25; p[6] = 1.2;
    p[27] = 1; p[28] = 74; p[29] = 33; p[30] = 18;
    p[78] = reverse;
    Engine engine(audio.data(), n), reference(audio.data(), n);
    OutputCallback q;
    constexpr int start = SR * 3;
    for (auto e : {&engine, &reference}) {
        e->configure(p, 0, n, false, 0, true);
        e->seek(start);
    }
    q.playedPosition = start;
    std::array<float, 1024> actual {}, expected {};
    for (int i = 0; i < 220; ++i) {
        while (q.fill(engine, 8)) {}
        const int frames = 133 + i * 31 % 367;
        assert(reference.process(expected.data(), frames) == frames);
        q.onAudioReady(nullptr, actual.data(), frames);
        for (int j = 0; j < frames * 2; ++j) assert(actual[j] == expected[j]);
        const int gap = SR / 2 + i * 31;
        const bool inside = i % 4 >= 2;
        const int cut = inside ? gap : 0;
        const int join = !inside ? 0 : (i % 2 == 0 ? SR : n - 2 * SR);
        const int left = i % 4 == 0 ? gap : 0;
        const int right = left ? n : n - gap;
        const auto heard = q.position();
        const auto change = engine.configure(p, left, right, false, 0, false, false, join, cut, heard);
        assert(change.seek == -1);
        q.applyEdit(change);
        assert(q.position() == heard + change.shift);
        const TrimWindow view {left, right, join, cut, reverse};
        const auto raw = view.source(q.position());
        const auto ref = static_cast<int64_t>(reference.position);
        assert(std::abs(raw - (reverse ? n - 1 - ref : ref)) <= 1024);
    }
    assert(q.underruns == 0 && q.currentEpoch == 1);
}

// A 4 ms device burst is shorter than one 512-frame producer block. When
// the moving edge is inside the lookahead, no partial block may play twice.
static void closeToCursor(const std::vector<float>& audio) {
    const int n = static_cast<int>(audio.size() / 2);
    Params p {};
    p[0] = 1;
    p[4] = p[32] = 100;
    Engine engine(audio.data(), n);
    OutputCallback q;
    engine.configure(p, 0, n, false, 0, true);
    constexpr int burst = 192;
    std::array<float, burst * 2> out {};
    for (int i = 0; i < 120; ++i) {
        while (!q.eof && q.fill(engine, 8)) {}
        q.onAudioReady(nullptr, out.data(), burst);
        assert(std::equal(out.begin(), out.end(), audio.begin() + i * burst * 2));
        if (i % 2 == 0) continue;
        const auto heard = q.position();
        const auto edit = engine.configure(p, 0, (i + 1) * burst + 2100, false, 0,
            false, false, 0, 0, heard);
        q.applyEdit(edit);
    }
    assert(q.underruns == 0 && q.currentEpoch == 2);
}

static void tinyLoop(const std::vector<float>& audio) {
    Params p {};
    p[0] = 1;
    p[4] = p[32] = 100;
    Engine engine(audio.data(), audio.size() / 2);
    OutputCallback q;
    engine.configure(p, 0, 240, true, 0, true);
    assert(q.fill(engine, 8) && q.queuedLoop());
    const auto edit = engine.configure(p, 0, 22000, true, 0, false, false, 0, 0,
        q.position(), q.queuedLoop());
    assert(edit.seek == 0);
    q.applyEdit(edit);
    assert(!q.queuedLoop() && q.fill(engine, 8));
    std::array<float, 4096> out {};
    q.onAudioReady(nullptr, out.data(), 2048);
    assert(std::equal(out.begin(), out.end(), audio.begin()));
    assert(!q.queuedLoop() && q.underruns == 0);
}

int main() {
    std::vector<float> audio(10 * SR * 2);
    for (int i = 0; i < static_cast<int>(audio.size()); ++i) {
        audio[i] = static_cast<float>(.22 * std::sin(i * .037) + .13 * std::cos(i * .067));
    }
    for (bool reverse : {false, true}) {
        continuous(audio, reverse, false);
        continuous(audio, reverse, true);
    }
    closeToCursor(audio);
    tinyLoop(audio);
    const TrimWindow all {0, 100000, 0, 0, false};
    const TrimWindow mid {0, 80000, 30000, 20000, false};
    const TrimWindow rev {0, 100000, 0, 0, true};
    const TrimWindow cutRev {0, 80000, 30000, 20000, true};
    // A genuine intersection with buffered audio needs fresh samples.
    assert(all.changeTo(mid, 29900, 30300).seek == 29900);
    assert(all.changeTo(mid, 31500, 38000).seek == 30000);
    assert(mid.changeTo(all, 29000, 31000).seek == 29000);
    assert(rev.changeTo(cutRev, 51000, 53333).seek == 50000);
    assert(cutRev.changeTo(rev, 48700, 53220).seek == 48700);
    assert(all.changeTo({1000, 32000, 0, 0, false}, 44000, 47000).seek == 1000);
    assert(all.changeTo({0, 40000, 40000, 60000, false}, 56000, 60000).seek == 0);
    std::cout << "Live trim: 880 changes, forward/reverse, independent pitch, effects and hardware reads OK\n";
}
