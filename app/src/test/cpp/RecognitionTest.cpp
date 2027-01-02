#include "Recognition.hpp"
#include <cassert>
#include <random>

using namespace studio::recognition;

int main() {
    assert(peaks(nullptr, MaxSamples).empty());
    std::vector<int16_t> pcm(MaxSamples);
    assert(peaks(pcm.data(), MaxSamples + 1).empty());
    assert(peaks(pcm.data(), 100).empty());
    assert(peaks(pcm.data(), 16000).empty());

    std::mt19937 random(87);
    for (auto& sample : pcm) sample = static_cast<int16_t>(random());
    const auto found = peaks(pcm.data(), MaxSamples);
    assert(found.size() > 100 && found.size() % 2 == 0);
    std::array<int, 4> byBand{};
    int previous = -1;
    for (size_t i = 0; i < found.size(); i += 2) {
        const int frame = found[i] & 0xffff;
        assert(frame >= previous && frame < MaxSamples / Hop - 45);
        previous = frame;
        const int band = found[i] >> 16;
        assert(band >= 0 && band < 4);
        ++byBand[band];
        const int hz = (found[i+1] & 0xffff) * 125 / 1024;
        assert(hz >= 250 && hz <= 5500);
        assert(band == (hz >= 520) + (hz >= 1450) + (hz >= 3500));
    }
    for (int n : byBand) assert(n > 0);
    assert(found == peaks(pcm.data(), MaxSamples));

    // High-amplitude sweeps exercise the unsigned 16-bit magnitude field.
    for (int i = 0; i < MaxSamples; ++i)
        pcm[i] = int16_t(32767 * std::sin(0.17 * i + .000004 * i * i));
    const auto sweep = peaks(pcm.data(), MaxSamples - 5);
    assert(!sweep.empty());
    return 0;
}
