#pragma once

#include "Spectrum.hpp"
#include <cstring>

namespace studio {

// Separate from the EQ graph: closing that graph must not interrupt the background.
// The audio thread only copies the final samples being sent to the device. Neither
// thread waits for the other; a contended visual update can simply be dropped.
class VisualTap {
public:
    static constexpr int N = 1024;
    using Window = std::array<float, N * 2>;

    void clear() { epoch.fetch_add(1, std::memory_order_relaxed); }

    void enable(bool active) {
        clear();
        enabled.store(active, std::memory_order_release);
    }

    void push(const float* stereo, int frames) {
        if (!begin(frames, 48000)) return;
        const int count = std::min(frames, N);
        stereo += (frames - count) * 2;
        const int first = std::min(count, N - offset);
        std::memcpy(samples.data() + offset * 2, stereo, first * 2 * sizeof(float));
        if (count > first) {
            std::memcpy(samples.data(), stereo + first * 2, (count - first) * 2 * sizeof(float));
        }
        finish(count);
    }

    // Media3's preview sink supplies decoded PCM16, not the editor's Oboe stream.
    void pushPreview(const int16_t* pcm, int frames, int channels, int rate) {
        if (channels < 1 || channels > 8 || rate < 8000 || rate > 384000 || !begin(frames, rate)) return;
        const int count = std::min(frames, N);
        pcm += (frames - count) * channels;
        for (int i = 0; i < count; ++i, pcm += channels) {
            const int pos = ((offset + i) & (N - 1)) * 2;
            samples[pos] = pcm[0] / 32768.0f;
            samples[pos + 1] = pcm[channels == 1 ? 0 : 1] / 32768.0f;
        }
        finish(count);
    }

    bool snapshot(Window& destination, int& rate, uint32_t& generation, float& elapsed) {
        if (busy.test_and_set(std::memory_order_acquire)) return false;
        const bool valid = enabled.load(std::memory_order_relaxed) &&
            sampleEpoch == epoch.load(std::memory_order_relaxed) && fresh >= std::min(N, sampleRate / 160);
        if (valid) {
            const int start = (offset - size + N) & (N - 1);
            const int first = std::min(size, N - start);
            auto* out = destination.data();
            std::fill_n(out, (N - size) * 2, 0.f);
            out += (N - size) * 2;
            std::memcpy(out, samples.data() + start * 2, first * 2 * sizeof(float));
            std::memcpy(out + first * 2, samples.data(), (size - first) * 2 * sizeof(float));
            rate = sampleRate;
            generation = sampleEpoch;
            elapsed = static_cast<float>(fresh) / sampleRate;
            fresh = 0;
        }
        busy.clear(std::memory_order_release);
        return valid;
    }

private:
    Window samples {};
    std::atomic_flag busy = ATOMIC_FLAG_INIT;
    std::atomic<bool> enabled {false};
    std::atomic<uint32_t> epoch {1};
    uint32_t sampleEpoch = 0;
    int size = 0, offset = 0, fresh = 0, sampleRate = 48000;

    bool begin(int frames, int rate) {
        if (frames <= 0 || !enabled.load(std::memory_order_acquire) ||
            busy.test_and_set(std::memory_order_acquire)) return false;
        const auto current = epoch.load(std::memory_order_relaxed);
        if (sampleEpoch != current || sampleRate != rate) {
            sampleEpoch = current;
            sampleRate = rate;
            size = offset = fresh = 0;
        }
        return true;
    }

    void finish(int count) {
        offset = (offset + count) & (N - 1);
        size = std::min(N, size + count);
        fresh = std::min(sampleRate, fresh + count);
        busy.clear(std::memory_order_release);
    }
};

inline VisualTap visualTap;

// Port of Butterchurn's AudioLevels (src/audio/audioLevels.js, MIT,
// Copyright (c) 2013-2018 Jordan Berg). Uses our existing stereo FFT and
// sample clock instead of Web Audio. Absolute loudness gates the relative
// bands, so quiet passages, reverb tails and silence stay quiet.
class ButterchurnLevels {
    using Bands = std::array<float, 3>;
    StereoFFT<VisualTap::N> fft;
    VisualTap::Window pcm {};
    Bands avg {}, longAvg {};
    float lowMean = 0.f, pulse = 0.f;
    uint32_t epoch = 0;
    int frame = 0, previousRate = 0;

public:
    using Output = std::array<float, 7>; // bass, mid, treble, RMS, pan, stereo width, bass attack

    bool read(VisualTap& tap, Output& out) {
        int rate;
        uint32_t generation;
        float dt;
        if (!tap.snapshot(pcm, rate, generation, dt)) return false;
        if (epoch != generation || previousRate != rate) {
            epoch = generation;
            previousRate = rate;
            avg.fill(0.f);
            longAvg.fill(0.10f);
            lowMean = pulse = 0.f;
            frame = 0;
        }
        fft.transform(pcm.data());
        const auto bin = [rate](float hz) {
            return std::clamp(static_cast<int>(std::round(hz * VisualTap::N / rate)), 1, VisualTap::N / 2);
        };
        const int edges[] = {bin(20), bin(320), bin(2800), bin(11025)};
        const float timeScale = 30.f * std::clamp(dt, 1.f / 144.f, 1.f / 15.f);
        const float slow = std::pow(frame < 50 ? .9f : .992f, timeScale);
        if (frame < 50) ++frame;
        const int kickEnd = std::min(edges[1], bin(210));
        float lowPower = 0.f;
        for (int i = 0; i < 3; ++i) {
            float imm = 0.f;
            for (int k = edges[i]; k < edges[i + 1]; ++k) {
                const float amplitude = fft.magnitude(k);
                imm += amplitude;
                if (k < kickEnd) lowPower += amplitude * amplitude;
            }
            const float fast = std::pow(imm > avg[i] ? .2f : .5f, timeScale);
            avg[i] = avg[i] * fast + imm * (1.f - fast);
            longAvg[i] = longAvg[i] * slow + imm * (1.f - slow);
            const float attenuated = avg[i] / std::max(.025f, longAvg[i]);
            const float instantaneous = imm / std::max(.025f, longAvg[i]);
            const float gate = avg[i] / (avg[i] + .065f);
            out[i] = gate * std::min(1.f, .36f * attenuated + .12f * instantaneous);
        }

        // Compare each low-frequency attack with the preceding bass, so a held
        // note doesn't pin the motion at its peak. Use the audio clock at any FPS.
        const float low = std::sqrt(lowPower);
        const float onset = std::clamp((low - 1.16f * lowMean - .012f) * 1.8f / (low + .055f), 0.f, 1.f);
        lowMean += (low - lowMean) * (1.f - std::exp(-dt / .125f));
        pulse = std::max(onset, pulse * std::exp(-dt / .135f));
        out[6] = pulse;

        float left = 0.f, right = 0.f, side = 0.f;
        for (int i = 0; i < VisualTap::N; ++i) {
            const float l = pcm[2 * i], r = pcm[2 * i + 1];
            left += l * l;
            right += r * r;
            side += (l - r) * (l - r);
        }
        const float total = left + right;
        const float rms = std::sqrt(total / (VisualTap::N * 2));
        out[3] = rms / (rms + .14f);
        out[4] = (right - left) / (total + .003f);
        out[5] = std::sqrt(side / (2.f * total + .003f));
        for (auto& level : out) if (!std::isfinite(level)) level = 0.f;
        return true;
    }
};

} // namespace studio
