#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <complex>
#include <cstdint>
#include <cstring>
#include <mutex>

namespace studio {

// One producer (Oboe), short independent reads for the scope and FFT.
// Pack each stereo pair into a single atomic: the audio callback never waits
// on a reader, and a preempted reader cannot race a non-atomic ring overwrite.
class SpectrumTap {
    static constexpr int CAPACITY = 32768;
    static_assert(std::atomic<uint64_t>::is_always_lock_free);
    static_assert(sizeof(float) * 2 == sizeof(uint64_t));
    std::array<std::atomic<uint64_t>, CAPACITY> ring {};
    alignas(64) std::atomic<uint64_t> end {0};
    std::atomic<uint64_t> first {0};

public:
    std::atomic<bool> enabled {false};

    void clear() {
        first.store(end.load(std::memory_order_acquire), std::memory_order_release);
    }

    void push(const float* pcm, int frames) {
        if (frames <= 0 || !enabled.load(std::memory_order_acquire)) return;
        const auto start = end.load(std::memory_order_relaxed);
        for (int i = std::max(0, frames - CAPACITY); i < frames; ++i) {
            uint64_t pair;
            std::memcpy(&pair, pcm + 2 * i, sizeof(pair));
            ring[(start + i) & (CAPACITY - 1)].store(pair, std::memory_order_relaxed);
        }
        end.store(start + frames, std::memory_order_release);
    }

    bool snapshot(float* result, int frames) const {
        if (frames <= 0 || frames > CAPACITY / 2) return false;
        const auto valid = first.load(std::memory_order_acquire);
        const auto stop = end.load(std::memory_order_acquire);
        if (stop <= valid) return false;
        const auto count = std::min<uint64_t>(frames, stop - valid);
        const auto start = stop - count;
        std::fill_n(result, (frames - count) * 2, 0.f);
        result += (frames - count) * 2;
        for (uint64_t i = 0; i < count; ++i) {
            const auto pair = ring[(start + i) & (CAPACITY - 1)].load(std::memory_order_relaxed);
            std::memcpy(result + i * 2, &pair, sizeof(pair));
        }
        return end.load(std::memory_order_acquire) - start < CAPACITY &&
            first.load(std::memory_order_acquire) == valid;
    }
};

inline SpectrumTap spectrumTap;

template<int N>
class StereoFFT {

    using Complex = std::complex<float>;

    static constexpr float PI_F = 3.14159265358979323846f;

    std::array<Complex, N> data {};

    std::array<Complex, N / 2> twiddles {};

    std::array<float, N> window {};

    std::array<int, N> reverse {};

    std::array<float, N / 2> levels {};

    float windowSum = 0;

public:

    enum class Window { Blackman, PeriodicHann, InteriorHann };

    StereoFFT(Window kind = Window::Blackman) {

        int bits = 0;

        while ((1 << bits) < N) ++bits;

        for (int i = 0; i < N; ++i) {

            const float phase = 2.0f * PI_F * i / (N - 1);

            if (kind == Window::InteriorHann) {
                const double weight = std::sin(3.141592653589793 * (i + 1) / (N + 1));
                window[i] = static_cast<float>(weight * weight);
            } else {
                window[i] = kind == Window::PeriodicHann
                    ? 0.5f - 0.5f * std::cos(2.0f * PI_F * i / N)
                    : 0.42f - 0.5f * std::cos(phase) + 0.08f * std::cos(phase * 2.0f);
            }

            windowSum += window[i];

            int value = i;
            int result = 0;

            for (int k = 0; k < bits; ++k) {

                result = (result << 1) | (value & 1);
                value >>= 1;
            }

            reverse[i] = result;
        }

        for (int i = 0; i < N / 2; ++i) {

            const float angle = -2.0f * PI_F * i / N;

            twiddles[i] = Complex(std::cos(angle), std::sin(angle));
        }

        levels.fill(-155.0f);
    }

    void transform(const float* pcm) {

        for (int i = 0; i < N; ++i) {

            data[reverse[i]] = Complex(
                pcm[i * 2] * window[i],
                pcm[i * 2 + 1] * window[i]
            );
        }

        runTransform();
    }

    // A separate FFT instance for short, mono song identification windows.
    void monoPower(const int16_t* end, int available, float* bins) {
        const int start = std::max(0, N - available);
        for (int i = 0; i < start; ++i) data[reverse[i]] = {};
        for (int i = start; i < N; ++i) data[reverse[i]] = {end[i - N] * window[i], 0.f};
        runTransform();
        for (int i = 0; i <= N / 2; ++i) bins[i] = std::norm(data[i]);
    }

private:
    void runTransform() {
        for (int size = 2; size <= N; size <<= 1) {

            const int half = size / 2;
            const int step = N / size;

            for (int offset = 0; offset < N; offset += size) {

                for (int j = 0; j < half; ++j) {

                    const Complex a = data[offset + j];
                    const Complex b = data[offset + j + half] * twiddles[j * step];

                    data[offset + j] = a + b;
                    data[offset + j + half] = a - b;
                }
            }
        }

    }

public:
    // Both channels are packed into one FFT. Do not mix to mono: the two
    // channels can be out of phase after stereo widening or 8D processing.
    float stereoPower(int k) const {
        const Complex a = data[k];
        const Complex b = std::conj(data[N - k]);
        return std::max(std::norm(a + b), std::norm(a - b));
    }

    float magnitude(int k) const {
        return std::sqrt(stereoPower(k)) / windowSum;
    }

    void calculate(const float* pcm) {
        transform(pcm);
        const float scale = 1.0f / windowSum;

        levels[0] = -155.0f;

        for (int k = 1; k < N / 2; ++k) {

            const float power = stereoPower(k) * scale * scale;

            levels[k] = std::max(-155.0f, 10.0f * std::log10(std::max(1e-16f, power)));
        }
    }

    float band(float frequency, float nextFrequency) const {

        const float bin = std::clamp(
            frequency * N / 48000.0f,
            1.0f,
            N / 2.0f - 2.0f
        );

        const int first = static_cast<int>(bin);

        const int last = std::clamp(
            static_cast<int>(nextFrequency * N / 48000.0f),
            first,
            N / 2 - 1
        );

        if (last <= first + 1) {

            const float fraction = bin - first;

            return levels[first] + (levels[first + 1] - levels[first]) * fraction;
        }

        float peak = -155.0f;

        for (int i = first; i <= last; ++i) peak = std::max(peak, levels[i]);

        return peak;
    }
};

class SpectrumAnalyzer {

    static constexpr int MAX_POINTS = 1024;

    StereoFFT<8192> low;
    StereoFFT<2048> high;

    std::array<float, 8192 * 2> pcm {};
    std::array<float, MAX_POINTS + 1> frequencies {};
    std::array<float, MAX_POINTS> crossover {};

    int points = 0;

    void resize(int n) {

        if (points == n) return;

        points = n;

        for (int i = 0; i <= n; ++i) {

            const float t = static_cast<float>(i) / std::max(1, n - 1);

            frequencies[i] = 20.0f * std::pow(1000.0f, t);

            if (i == n) break;

            float v = std::clamp((frequencies[i] - 300.0f) / 550.0f, 0.0f, 1.0f);

            crossover[i] = v * v * (3.0f - 2.0f * v);
        }
    }

public:

    bool analyze(float* output, int n) {

        if (n < 2 || n > MAX_POINTS) return false;

        resize(n);

        if (!spectrumTap.snapshot(pcm.data(), 8192)) return false;

        low.calculate(pcm.data());

        high.calculate(pcm.data() + (8192 - 2048) * 2);

        for (int i = 0; i < n; ++i) {

            const float f = frequencies[i];
            const float next = frequencies[i + 1];

            if (f <= 300.0f) {

                output[i] = low.band(f, next);

            } else if (f >= 850.0f) {

                output[i] = high.band(f, next);

            } else {

                const float a = low.band(f, next);
                const float b = high.band(f, next);

                output[i] = a + (b - a) * crossover[i];
            }
        }

        return true;
    }
};

inline SpectrumAnalyzer& spectrumAnalyzer() {
    static SpectrumAnalyzer analyzer;
    return analyzer;
}

inline std::mutex spectrumCalculationMutex;

}
