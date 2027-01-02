#pragma once
#include "Dsp.hpp"
#include <memory>

namespace studio {

// A single producer and output queue serve the whole mix. The first lane
// supplies the transport clock. No work or allocation moves to Oboe's callback.
class StemEngine final : public Engine {
public:
    static constexpr int Count = 4;
    using Sources = std::array<const float*, Count>;
    using Settings = std::array<Params, Count>;
    using Windows = std::array<int64_t, Count * 3>;
private:
    static constexpr int Block = 512;
    std::array<std::unique_ptr<Engine>, Count - 1> extra;
    std::array<Smooth, Count> levels{};
    std::array<float, Block * 2> scratch{};
    Engine& lane(int i) { return i ? *extra[i - 1] : *this; }

public:
    StemEngine(const Sources& sources, int64_t frames) : Engine(sources[0], frames) {
        for (int i = 1; i < Count; ++i) extra[i - 1] = std::make_unique<Engine>(sources[i], frames);
    }

    LiveTrim setMix(const Params& clock, Settings& settings, const Windows& windows,
                    int audible, int64_t start, int64_t end, bool loop, int64_t tail,
                    bool immediate, int64_t join, int64_t skip, int64_t heard, bool queued) {
        LiveTrim result;
        bool realign = false;
        for (int i = 0; i < Count; ++i) {
            auto& engine = lane(i);
            auto& params = settings[i];
            // Guard against presets or a restored take carrying another tempo.
            params[0] = clock[0];
            std::copy(clock.begin()+82, clock.begin()+ORBIT_MODE, params.begin()+82);
            const LiveTrim update = engine.configure(params, start, end, loop, tail,
                    immediate, false, join, skip, heard, queued);
            engine.setLaneWindow(windows[i*3], windows[i*3+1], windows[i*3+2] != 0);
            levels[i].set((audible & (1 << i)) ? clamp(clock[4] / 100., 0., 3.) : 0., immediate, 384);
            if (!i) result = update;
            // Reverse belongs to each lane. A live splice may have different
            // source coordinates for reversed readers but has only one clock.
            else if (update.shift != result.shift || update.seek != result.seek ||
                     engine.position != position) realign = true;
        }
        if (realign) {
            const int64_t at = result.seek >= 0 ? result.seek :
                std::clamp<int64_t>(heard + result.shift, start, end - 1);
            seekAll(at);
            result = {0, at};
        }
        return result;
    }

    void seekAll(int64_t frame) {
        for (int i = 0; i < Count; ++i) {
            lane(i).seek(frame);
            levels[i].set(levels[i].target, true);
        }
    }

    int process(float* dst, int count) override {
        double maximum = 0.;
        int total = 0;
        while (total < count) {
            const int want = std::min(Block, count - total);
            const int n = Engine::process(scratch.data(), want);
            if (!n) break;
            float* block = dst + 2 * total;
            std::fill_n(block, 2 * n, 0.f);
            for (int i = 0; i < Count; ++i) {
                // Even muted readers keep their phase and effects history.
                if (i) {
                    const int got = lane(i).process(scratch.data(), want);
                    if (got < n) std::fill(scratch.begin()+2*got, scratch.begin()+2*n, 0.f);
                }
                auto& gain = levels[i];
                if (!gain.remaining && gain.value == 0.) continue;
                for (int j = 0; j < n; ++j) {
                    const float g = static_cast<float>(gain.tick());
                    block[2*j] += g * scratch[2*j];
                    block[2*j+1] += g * scratch[2*j+1];
                }
            }
            for (int j = 0; j < n*2; ++j) maximum = std::max(maximum, std::abs(double(block[j])));
            total += n;
            if (n < want) break;
        }
        peak = maximum;
        return total;
    }

    bool aligned() const {
        for (const auto& p : extra) {
            if (p->position != position || p->loopIteration != loopIteration) return false;
        }
        return true;
    }
};
} // namespace studio
