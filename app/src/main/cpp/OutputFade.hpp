#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>

namespace studio {

// Playback only. The audio callback is the sole reader/writer of the ramp
// state. The producer publishes a target. No allocations or locks on Oboe.
class OutputFade {
    static_assert(std::atomic<float>::is_always_lock_free, "Target must be lock-free");
    static constexpr int Ramp = 1200;  // 25 ms at the fixed 48 kHz output rate
    std::atomic<float> target{1.f};
    float current = 1.f;
    float goal = 1.f;
    float step = 0.f;
    int left = 0;
    bool started = false;

public:
    void set(float value) {
        if (std::isfinite(value))
            target.store(std::clamp(value, 0.f, 1.f), std::memory_order_relaxed);
    }

    void apply(float* out, int frames) {
        if (frames <= 0) return;
        const float request = target.load(std::memory_order_relaxed);
        if (!started) {
            started = true;
            current = goal = request;
        }
        if (request != goal) {
            goal = request;
            step = (current - goal) / Ramp;
            left = Ramp;
        }
        if (left == 0 && current == 1.f) return;
        for (int i = 0; i < frames; ++i) {
            if (left > 0) {
                current = goal + step * static_cast<float>(--left);
            }
            out[2 * i] *= current;
            out[2 * i + 1] *= current;
        }
    }

    float gain() const { return current; } // callback thread only
};
} // namespace studio
