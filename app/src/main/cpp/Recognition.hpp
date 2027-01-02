#pragma once

// Peak extraction adapted from shazamio-core 2.1.0 (MIT).
// See assets/licenses/shazamio-core.txt. Input is 16 kHz signed mono PCM.
#include "Spectrum.hpp"
#include <vector>

namespace studio::recognition {
constexpr int MaxSamples = 12 * 16000;
constexpr int Hop = 128;
constexpr int Size = 2048;
constexpr int Bins = Size / 2 + 1;

struct Frame {
    std::array<float, Bins> power{};
    std::array<float, Bins> spread{};
};

// Each pair holds (band, frame) and (log magnitude, frequency bin in 1/64ths).
// JNI copies only these peaks. No playback tap, PCM file or shared FFT state.
inline std::vector<int32_t> peaks(const int16_t* mono, int count) {
    std::vector<int32_t> result;
    if (mono == nullptr || count < 16000 || count > MaxSamples) return result;
    using FFT = StereoFFT<Size>;
    FFT fft(FFT::Window::InteriorHann);
    // The oldest frame used is 90 hops back. Untouched slots represent silence.
    std::vector<Frame> history(128);
    result.reserve(2048);
    for (int n = 0; n < count / Hop; ++n) {
        auto ago = [&](int lag) -> Frame& { return history[(n + 128 - lag) & 127]; };
        auto& current = ago(0);
        const int end = (n + 1) * Hop;
        fft.monoPower(mono + end, end, current.power.data());
        for (float& p : current.power) p = std::max(p / 131072.f, 1e-10f);
        const auto& p = current.power;
        for (int b = 0; b < Bins - 2; ++b)
            current.spread[b] = std::max({p[b], p[b + 1], p[b + 2]});
        for (int lag : {1, 3, 6}) {
            auto& prior = ago(lag).spread;
            for (int b = 0; b < Bins - 2; ++b)
                prior[b] = std::max(prior[b], current.spread[b]);
        }
        if (n < 45) continue;

        const auto& candidate = ago(45).power;
        const auto& reference = ago(48).spread;
        for (int b = 10; b <= 1014; ++b) {
            const float peak = candidate[b];
            const int center = b - 1;
            if (peak < 1.f / 64 || peak < reference[center]) continue;
            bool highest = true;
            for (int d : {2, 3, 6, 9}) {
                if (peak <= reference[center - d] || peak <= reference[center + d]) {
                    highest = false;
                    break;
                }
            }
            if (!highest) continue;
            for (int d : {4, 7, 14, 21, 28, 35, 42}) {
                if (peak <= ago(48 - d).spread[center] || peak <= ago(48 + d).spread[center]) {
                    highest = false;
                    break;
                }
            }
            if (!highest) continue;

            auto magnitude = [](float value) {
                return std::max(std::log(value), 1.f / 64) * 1477.3f + 6144.f;
            };
            const float mid = magnitude(peak);
            const float left = magnitude(candidate[b - 1]), right = magnitude(candidate[b + 1]);
            const float curve = 2 * mid - left - right;
            const float offset = curve > 0.f ? (right - left) * 32 / curve : 0.f;
            const int bin = b * 64 + int(std::clamp(offset, -32.f, 32.f));
            const int hz = bin * 125 / 1024;
            if (hz < 250 || hz > 5500) continue;
            const int band = (hz >= 520) + (hz >= 1450) + (hz >= 3500);
            result.push_back((band << 16) | (n - 45));
            result.push_back(static_cast<int32_t>((uint32_t(mid) << 16) | uint32_t(bin)));
        }
    }
    return result;
}
} // namespace studio::recognition
