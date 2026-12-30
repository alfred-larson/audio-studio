// Host test: compile with C++17 and the app/src/main/cpp and Oboe include directories.
#include "AudioOutput.hpp"
#include <cassert>
#include <iostream>

using namespace studio;

int main() {
    std::vector<float> pcm(SR * 2, .25f);
    std::fill(pcm.begin() + SR, pcm.end(), -.5f);
    Params p {};
    p[0] = 1.;
    p[4] = p[32] = 100.;
    Engine engine(pcm.data(), SR);
    engine.configure(p, 0, SR, false, 0, true);
    OutputCallback q;
    q.readCounter = q.writeCounter = UINT32_MAX - 4;
    std::array<float, 2048> output {};
    auto read = [&](int frames, float expected) {
        q.onAudioReady(nullptr, output.data(), frames);
        for (int i = 0; i < frames * 2; ++i) assert(output[i] == expected);
    };
    assert(q.fill(engine, 8) && q.queued() == 8);
    read(192, .25f);
    for (int i = 0; i < 100; ++i) {
        const int position = i % 2 ? 0 : SR / 2;
        engine.seek(position);
        q.invalidate(position);
        read(192, i % 2 ? -.5f : .25f);
        assert(q.fill(engine, 12) && q.queued() <= OutputCallback::SLOTS);
        read(1024, i % 2 ? .25f : -.5f);
        while (q.fill(engine, 12)) {}
    }
    assert(q.underruns == 0);
    engine.seek(SR - 56);
    q.invalidate(SR - 56);
    assert(q.fill(engine, 12) && q.eof);
    q.onAudioReady(nullptr, output.data(), 192);
    for (int i = 0; i < 384; ++i) assert(output[i] == (i < 112 ? -.5f : 0.f));
    assert(q.underruns == 0 && q.silenceAfterEnd == 136);
    engine.seek(0);
    q.invalidate(0);
    assert(q.fill(engine, 8));
    for (int i = 0; i < 4; ++i) read(1024, .25f);
    read(192, 0.f);
    assert(q.underruns == 1);
    std::cout << "100 seeks, ring wrap, EOF and real underrun OK\n";
}
