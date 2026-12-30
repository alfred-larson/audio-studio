#pragma once

#include <algorithm>
#include <array>
#include <cstdint>
#include "Dsp.hpp"

namespace studio {

// Runs on the producer only. The Oboe callback still consumes ordinary
// stereo slots and never acquires, releases, or even sees a decoder.
class OutputJoin {
    static constexpr int CHUNK = 512;
    Engine* outgoing = nullptr;
    int64_t lead = 0;
    int length = 0;
    int elapsed = 0;
    std::array<float, CHUNK * 2> scratch {};

public:
    bool active() const { return outgoing != nullptr; }
    void clear() { outgoing = nullptr; }

    void begin(Engine& old, int requested) {
        clear();
        if (!old.canFinish()) return;
        outgoing = &old;
        const int64_t left = old.musicRemaining();
        length = static_cast<int>(std::min<int64_t>(std::max(0, requested), left));
        lead = left - length;
        elapsed = 0;
    }

    int render(Engine& incoming, float* out, int count) {
        if (!outgoing) return incoming.process(out, count);
        if (!length) {
            // Gapless: include every sample of the outgoing render. A track
            // boundary can land in the middle of any hardware buffer.
            const int n = outgoing->process(out, count);
            if (n == count) return n;
            clear();
            return n + incoming.process(out + 2 * n, count - n);
        }

        int used = 0;
        if (lead > 0) {
            const int want = static_cast<int>(std::min<int64_t>(count, lead));
            used = outgoing->process(out, want);
            lead -= used;
            if (used == count) return used;
            if (used < want) clear();
        }
        const int fresh = incoming.process(out + 2 * used, count - used);
        int mixed = 0;
        while (active() && mixed < fresh) {
            const int want = std::min({fresh - mixed, length - elapsed, CHUNK});
            const int n = outgoing->process(scratch.data(), want);
            for (int i = 0; i < n; ++i) {
                // Smooth complementary gains avoid a boost when the samples
                // are correlated and have zero slope at both endpoints.
                const float t = length > 1 ? static_cast<float>(elapsed + i) / (length - 1) : 1.f;
                const float gain = t * t * (3.f - 2.f * t);
                float* pair = out + (used + mixed + i) * 2;
                for (int ch = 0; ch < 2; ++ch) {
                    pair[ch] = scratch[2 * i + ch] * (1.f - gain) + pair[ch] * gain;
                }
            }
            elapsed += n;
            mixed += n;
            if (n < want || elapsed == length) clear();
        }
        if (incoming.finished) clear();
        return used + fresh;
    }
};

} // namespace studio
