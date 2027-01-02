#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>
#include <limits>

#include "SpeedSweep.hpp"
#include "Orbit.hpp"
#include "LiveTrim.hpp"

namespace studio {

constexpr int SR = 48000;
constexpr int ORBIT_MODE = 89 + SpeedPath::maxPoints;
constexpr int ORBIT_ARC = ORBIT_MODE + 1;
constexpr int ORBIT_HOLD = ORBIT_MODE + 2;
constexpr int PARAM_COUNT = ORBIT_MODE + 3;

constexpr double PI = 3.14159265358979323846;
constexpr double TAU = PI * 2.0;

using Params = std::array<double, PARAM_COUNT>;

inline double clamp(double value, double low, double high) {
    return std::max(low, std::min(high, value));
}

inline double dbGain(double db) {
    return std::pow(10.0, db / 20.0);
}

inline double onePole(double frequency) {
    return 1.0 - std::exp(-TAU * frequency / SR);
}

struct Stereo {
    double l = 0.0;
    double r = 0.0;
};

inline Stereo mix(Stereo a, Stereo b, double t) {
    return {a.l + (b.l - a.l) * t, a.r + (b.r - a.r) * t};
}

struct Smooth {
    double value = 0.0;
    double target = 0.0;
    double step = 0.0;
    int remaining = 0;

    void set(double next, bool immediate, int samples = 1200) {
        if (immediate) {
            value = target = next;
            step = 0.0;
            remaining = 0;
            return;
        }
        if (next == target) return;
        target = next;
        remaining = samples;
        step = (target - value) / remaining;
    }

    inline double tick() {
        if (remaining > 0) {
            value += step;
            if (--remaining == 0) value = target;
        }
        return value;
    }
};

class DelayLine {
    std::vector<float> data;
    int index = 0;

public:
    explicit DelayLine(int size) : data(size + 4, 0.0f) {}

    void clear() {
        std::fill(data.begin(), data.end(), 0.0f);
        index = 0;
    }

    inline void write(double x) { data[index] = static_cast<float>(x); }

    inline double read(double delay) const {
        delay = clamp(delay, 0.0, data.size() - 2.0);
        double position = index - delay;
        if (position < 0.0) {
            position += data.size();
            // At 180° sin(pi) leaves a tiny positive ear delay. Wrapping
            // index zero can round the read position to exactly data.size().
            if (position >= data.size()) position = 0.0;
        }
        int a = static_cast<int>(position);
        int b = a + 1;
        if (b >= static_cast<int>(data.size())) b = 0;
        const double f = position - a;
        return data[a] + (data[b] - data[a]) * f;
    }

    inline void next() {
        if (++index >= static_cast<int>(data.size())) index = 0;
    }
};

enum class FilterType { Off, Bell, Shelf, HighPass, LowPass };

using Coeff = std::array<double, 5>;

inline Coeff coefficients(
    FilterType type,
    double frequency,
    double q,
    double gain
) {
    if (type == FilterType::Off ||
        (gain == 0.0 && (type == FilterType::Bell || type == FilterType::Shelf))) {
        return {1, 0, 0, 0, 0};
    }

    frequency = clamp(frequency, 10.0, SR * 0.475);
    q = clamp(q, 0.1, 12.0);

    const double omega = TAU * frequency / SR;
    const double c = std::cos(omega);
    const double s = std::sin(omega);
    const double A = std::pow(10.0, gain / 40.0);
    const double alpha = s / (2.0 * q);

    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a0 = 1.0, a1 = 0.0, a2 = 0.0;

    switch (type) {
        case FilterType::Bell:
            b0 = 1 + alpha * A;
            b1 = -2 * c;
            b2 = 1 - alpha * A;
            a0 = 1 + alpha / A;
            a1 = -2 * c;
            a2 = 1 - alpha / A;
            break;
        case FilterType::Shelf: {
            const double t = 2 * std::sqrt(A) * alpha;
            b0 = A * (A + 1 - (A - 1) * c + t);
            b1 = 2 * A * (A - 1 - (A + 1) * c);
            b2 = A * (A + 1 - (A - 1) * c - t);
            a0 = A + 1 + (A - 1) * c + t;
            a1 = -2 * (A - 1 + (A + 1) * c);
            a2 = A + 1 + (A - 1) * c - t;
            break;
        }
        case FilterType::HighPass:
            b0 = (1 + c) * 0.5;
            b1 = -(1 + c);
            b2 = b0;
            a0 = 1 + alpha;
            a1 = -2 * c;
            a2 = 1 - alpha;
            break;
        case FilterType::LowPass:
            b0 = (1 - c) * 0.5;
            b1 = 1 - c;
            b2 = b0;
            a0 = 1 + alpha;
            a1 = -2 * c;
            a2 = 1 - alpha;
            break;
        default:
            break;
    }

    return {b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
}

class Biquad {
    Coeff c {1, 0, 0, 0, 0};
    Coeff target {1, 0, 0, 0, 0};
    Coeff delta {};
    double z1L = 0, z2L = 0, z1R = 0, z2R = 0;
    int remaining = 0;
    bool active = false;

public:
    void clear() { z1L = z2L = z1R = z2R = 0.0; }

    void set(const Coeff& next, bool immediate) {
        if (!immediate && next == target) return;
        target = next;
        if (immediate) {
            c = target;
            remaining = 0;
            active = c != Coeff{1, 0, 0, 0, 0};
            if (!active) clear();
            return;
        }
        active = true;
        remaining = 1200;
        for (int i = 0; i < 5; ++i) delta[i] = (target[i] - c[i]) / remaining;
    }

    inline Stereo process(Stereo in) {
        if (!active) return in;
        if (remaining > 0) {
            for (int i = 0; i < 5; ++i) c[i] += delta[i];
            if (--remaining == 0) {
                c = target;
                if (c == Coeff{1, 0, 0, 0, 0}) {
                    active = false;
                    clear();
                    return in;
                }
            }
        }

        const double l = c[0] * in.l + z1L;
        const double r = c[0] * in.r + z1R;
        z1L = c[1] * in.l - c[3] * l + z2L;
        z2L = c[2] * in.l - c[4] * l;
        z1R = c[1] * in.r - c[3] * r + z2R;
        z2R = c[2] * in.r - c[4] * r;
        return {l, r};
    }
};

class Reverb {
    std::array<std::vector<float>, 8> lines;
    std::array<int, 8> indices {};
    std::array<double, 8> filtered {};
    std::array<double, 8> feedback {};
    DelayLine preL {SR / 2 + 16};
    DelayLine preR {SR / 2 + 16};
    double lowL = 0, lowR = 0;
    double lastDecay = -1.0;

public:
    Reverb() {
        constexpr double lengths[8] = {
            0.0297, 0.0371, 0.0411, 0.0437,
            0.0313, 0.0337, 0.0391, 0.0473
        };
        for (int i = 0; i < 8; ++i) {
            const int size = static_cast<int>(std::round(SR * lengths[i])) | 1;
            lines[i].resize(size, 0.0f);
        }
    }

    void configure(double decay) {
        decay = clamp(decay, 0.1, 20.0);
        if (decay == lastDecay) return;
        lastDecay = decay;
        for (int i = 0; i < 8; ++i) {
            feedback[i] = std::pow(0.001, lines[i].size() / (SR * decay));
        }
    }

    void clear() {
        for (auto& line : lines) std::fill(line.begin(), line.end(), 0.0f);
        indices.fill(0);
        filtered.fill(0);
        preL.clear();
        preR.clear();
        lowL = lowR = 0.0;
    }

    inline Stereo process(
        Stereo in,
        double preDelay,
        double damping,
        double width,
        double lowCut
    ) {
        lowL += lowCut * (in.l - lowL);
        lowR += lowCut * (in.r - lowR);
        preL.write(in.l - lowL);
        preR.write(in.r - lowR);

        const double inputL = preL.read(preDelay);
        const double inputR = preR.read(preDelay);
        preL.next();
        preR.next();

        double sum = 0.0;
        for (int i = 0; i < 8; ++i) {
            const double value = lines[i][indices[i]];
            filtered[i] += damping * (value - filtered[i]);
            sum += filtered[i];
        }
        sum *= 0.25;

        for (int i = 0; i < 8; ++i) {
            const double input = (i & 1) ? inputR : inputL;
            const double sign = (i & 2) ? -0.36 : 0.36;
            lines[i][indices[i]] = static_cast<float>(
                sign * input + (sum - filtered[i]) * feedback[i]
            );
            if (++indices[i] >= static_cast<int>(lines[i].size())) indices[i] = 0;
        }

        const auto& d = filtered;
        const double wetL = (d[0] + d[2] - d[4] - d[6] + 0.5 * (d[1] - d[3])) * 0.65;
        const double wetR = (d[1] + d[3] - d[5] - d[7] + 0.5 * (d[6] - d[4])) * 0.65;
        const double mid = (wetL + wetR) * 0.5;
        const double side = (wetL - wetR) * 0.5 * width;
        return {mid + side, mid - side};
    }
};

constexpr int TAPS = 32;
constexpr int PHASES = 256;

class SincBank {
    using Table = std::array<float, (PHASES + 1) * TAPS>;
    std::array<Table, 17> tables {};

public:
    SincBank() {
        for (int n = 0; n <= 16; ++n) {
            const double cutoff = 1.0 / (1.0 + n / 16.0);
            for (int phase = 0; phase <= PHASES; ++phase) {
                double sum = 0.0;
                for (int j = 0; j < TAPS; ++j) {
                    const double x = j - 15 - static_cast<double>(phase) / PHASES;
                    const double sinc = std::abs(x) < 1e-12
                        ? cutoff
                        : std::sin(PI * x * cutoff) / (PI * x);
                    const double window = std::abs(x) >= 16.0
                        ? 0.0
                        : 0.42 + 0.5 * std::cos(PI * x / 16.0) +
                          0.08 * std::cos(TAU * x / 16.0);
                    const double value = sinc * window;
                    tables[n][phase * TAPS + j] = static_cast<float>(value);
                    sum += value;
                }
                for (int j = 0; j < TAPS; ++j) {
                    tables[n][phase * TAPS + j] /= static_cast<float>(sum);
                }
            }
        }
    }

    const float* get(double ratio, double fraction) const {
        const int index = std::clamp(
            static_cast<int>(std::ceil((ratio - 1.0) * 16.0)),
            0,
            16
        );
        const int phase = std::clamp(
            static_cast<int>(fraction * PHASES + 0.5),
            0,
            PHASES
        );
        return tables[index].data() + phase * TAPS;
    }
};

inline const SincBank& sincBank() {
    static const SincBank instance;
    return instance;
}

class Reader {
    const float* data = nullptr;
    int64_t start = 0;
    int64_t end = 0;
    int64_t cutAt = 0;
    int64_t cutFrames = 0;
    double head = 0.0;
    double previous = 0.0;
    int age = 0;
    int hop = 1152;
    int overlap = 768;
    bool started = false;
    bool hasPrevious = false;

    inline const float* frameData(int64_t frame) const {
        // Reverse the retained sequence, not each side of the edit separately.
        int64_t source = reverse ? end - 1 - (frame - start) : frame;
        if (source >= cutAt) source += cutFrames;
        return data + source * 2;
    }

    inline Stereo at(int64_t index) const {
        if (index < start || index >= end) return {};
        const auto* frame = frameData(index);
        return {frame[0], frame[1]};
    }

    inline Stereo sample(double pos, double ratio) const {
        if (pos < start || pos >= end) return {};
        const int64_t index = static_cast<int64_t>(pos);
        const double f = pos - index;

        if (f < 1e-10 && ratio <= 1.0) return at(index);

        if (algorithm == 2) return mix(at(index), at(index + 1), f);

        if (algorithm == 1) {
            const Stereo a = at(index - 1);
            const Stereo b = at(index);
            const Stereo c = at(index + 1);
            const Stereo d = at(index + 2);

            auto cubic = [f](double p0, double p1, double p2, double p3) {
                return p1 + 0.5 * f * (
                    p2 - p0 + f * (
                        2 * p0 - 5 * p1 + 4 * p2 - p3 +
                        f * (3 * (p1 - p2) + p3 - p0)
                    )
                );
            };

            return {cubic(a.l, b.l, c.l, d.l), cubic(a.r, b.r, c.r, d.r)};
        }

        const float* kernel = sincBank().get(ratio, f);
        const int64_t first = index - 15;
        double left = 0.0;
        double right = 0.0;

        // A sinc kernel spanning the join must map every tap separately.
        // Otherwise samples from the removed interval bleed into the output.
        if (!reverse && first >= start && first + TAPS <= end) {
            // Keep the same float products and accumulation order as the
            // contiguous path, including the few kernels straddling a cut.
            const auto accumulate = [&](int begin, int limit) {
                const float* source = frameData(first + begin);
                for (int k = begin; k < limit; ++k, source += 2) {
                    left += source[0] * kernel[k];
                    right += source[1] * kernel[k];
                }
            };
            if (first < cutAt && first + TAPS > cutAt) {
                const int split = static_cast<int>(cutAt - first);
                accumulate(0, split);
                accumulate(split, TAPS);
            } else accumulate(0, TAPS);
        } else {
            for (int k = 0; k < TAPS; ++k) {
                const Stereo s = at(first + k);
                left += s.l * kernel[k];
                right += s.r * kernel[k];
            }
        }

        return {left, right};
    }

    double findMatch(
        double ideal,
        double reference,
        double maxStart,
        double ratio
    ) const {
        constexpr int radius = 576;
        constexpr int skip = 6;
        const int64_t ref = static_cast<int64_t>(reference);
        const int64_t center = static_cast<int64_t>(std::round(ideal));

        if (ref < start || ref >= end) return ideal;

        const int length = static_cast<int>(std::min<double>({
            480.0,
            overlap * ratio,
            static_cast<double>(end - ref - 2),
            static_cast<double>(end - center - 2)
        }));

        if (length < 24) return ideal;

        double referenceEnergy = 1e-12;
        for (int k = 0; k < length; k += skip) {
            const Stereo s = at(ref + k);
            referenceEnergy += s.l * s.l + s.r * s.r;
        }
        if (referenceEnergy < 1e-8) return ideal;

        double bestScore = -std::numeric_limits<double>::infinity();
        int64_t best = center;

        for (int pass = 0; pass < 2; ++pass) {
            const int step = pass == 0 ? 6 : 1;
            const int64_t from = pass == 0 ? center - radius : best - 6;
            const int64_t to = pass == 0 ? center + radius : best + 6;

            for (int64_t candidate = from; candidate <= to; candidate += step) {
                if (candidate < start || candidate > maxStart ||
                    candidate + length >= end) continue;

                double correlation = 0.0;
                double energy = 1e-12;

                for (int k = 0; k < length; k += skip) {
                    const float* a = frameData(ref + k);
                    const float* b = frameData(candidate + k);
                    correlation += a[0] * b[0] + a[1] * b[1];
                    energy += b[0] * b[0] + b[1] * b[1];
                }

                const double offset = (candidate - ideal) / radius;
                const double score = correlation /
                    std::sqrt(energy * referenceEnergy) -
                    0.14 * offset * offset;

                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
        }

        if (!std::isfinite(bestScore)) return ideal;
        return clamp(best + (reference - ref), start, maxStart);
    }

    void beginGrain(double position, double speed, double ratio) {
        const int desiredHop = algorithm == 0 ? 1152 : algorithm == 1 ? 768 : 960;
        const int desiredOverlap = algorithm == 0 ? 768 : algorithm == 1 ? 576 : 120;
        const double available = (end - start) / ratio;

        hop = std::max(1, static_cast<int>(std::min(
            static_cast<double>(desiredHop),
            available * 0.5
        )));
        overlap = std::min(hop, desiredOverlap);
        hasPrevious = started;

        if (!started) {
            started = true;
            head = position;
            previous = position;
            age = 0;
            return;
        }

        previous = head;
        const double remaining = std::ceil((end - position) / speed);
        const double required = std::max(
            1.0,
            std::min(static_cast<double>(hop + overlap), remaining)
        );
        const double maxStart = std::max(
            static_cast<double>(start),
            end - 1.0 - (required - 1.0) * ratio
        );
        const double ideal = clamp(
            position + (speed - ratio) * overlap * 0.5,
            start,
            maxStart
        );

        if (algorithm == 0) head = findMatch(ideal, previous, maxStart, ratio);
        else if (algorithm == 1) head = ideal;
        else head = clamp(std::round(position), start, maxStart);

        age = 0;
    }

public:
    int algorithm = 0;
    bool independent = false;
    bool reverse = false;

    void setup(const float* source, int64_t a, int64_t b, int64_t join = 0, int64_t skip = 0) {
        data = source;
        start = a;
        end = b;
        cutAt = join;
        cutFrames = skip;
    }

    void reset() {
        started = false;
        hasPrevious = false;
        head = previous = 0.0;
        age = 0;
    }

    void shift(int64_t frames) {
        head += frames;
        previous += frames;
    }

    inline Stereo read(double position, double speed, double pitchRatio) {
        if (!independent) {

            if (speed == 1.0 && position >= start && position < end) {

                const int64_t frame = static_cast<int64_t>(position);

                if (position == static_cast<double>(frame)) {

                    const float* source = frameData(frame);

                    return {
                        static_cast<double>(source[0]),
                        static_cast<double>(source[1])
                    };
                }
            }

            return sample(position, speed);
        }

        const double ratio = pitchRatio;

        if (!started || age >= hop) beginGrain(position, speed, ratio);

        Stereo result = sample(head, ratio);

        if (hasPrevious && age < overlap && previous < end) {
            Stereo old = sample(previous, ratio);
            double t = static_cast<double>(age + 1) / overlap;
            if (algorithm == 0) t = 0.5 - 0.5 * std::cos(PI * t);
            else if (algorithm == 1) t = t * t * (3.0 - 2.0 * t);
            result = mix(old, result, t);
        }

        head += ratio;
        previous += ratio;
        ++age;
        return result;
    }
};

class Engine {
    const float* data;
    int64_t total;
    bool growing = false;
    int64_t laneA = 0, laneB = 0;
    bool silenceInside = false;
    int64_t start = 0;
    int64_t end = 0;
    int64_t cutAt = 0;
    int64_t cutFrames = 0;
    bool loop = false;
    int64_t tailFrames = 0;
    int64_t tailPosition = 0;

    static constexpr int CONTROL_COUNT = 36;
    std::array<Smooth, CONTROL_COUNT> controls {};
    std::array<double, CONTROL_COUNT> currentValues {};
    std::array<int, CONTROL_COUNT> movingControls {};

    int movingCount = 0;
    std::array<Biquad, 13> filters {};
    Reader reader;
    Reader oldReader;
    int readerFade = 0;
    SweepClock sweep;
    double lastSpeed = 1.;
    double sweepFrom = 1., sweepTo = 1.;
    int speedFade = 0;
    Reverb reverb;
    DelayLine echoL {SR * 2 + 16};
    DelayLine echoR {SR * 2 + 16};
    DelayLine earL {SR / 200};
    DelayLine earR {SR / 200};

    double phase = 0;
    OrbitMotion orbit;
    double orbitFrames = 0.;
    Smooth angleOffset;
    double bassL = 0, bassR = 0;
    double shadowL = 0, shadowR = 0;
    double envelope = 0;
    bool configured = false;
    Stereo crushed {};
    int crushRemaining = 0;

public:
    double position = 0;
    double peak = 0;
    bool finished = false;
    uint64_t loopIteration = 0;

    virtual ~Engine() = default;

    // Editing a single lane leaves silence on the common timeline. A zero
    // width range means the entire lane is enabled. Gate before the effects
    // so that delay and reverb can ring out across a muted region.
    void setLaneWindow(int64_t a, int64_t b, bool inside) {
        laneA = a;
        laneB = b;
        silenceInside = inside;
    }

    Engine(const float* source, int64_t frames) :
        data(source), total(frames), end(frames) {
        (void)sincBank();
    }

    // Called only by the DSP producer, never by the hardware callback. Readers
    // keep their overlap, filters and clock when the file mapping grows.
    void remap(const float* source, int64_t frames) {
        data = source;
        total = frames;
        reader.setup(data, start, end, cutAt, cutFrames);
        oldReader.setup(data, start, end, cutAt, cutFrames);
    }

    bool canFinish() const { return configured && !finished && !loop && !growing; }

    int64_t musicRemaining() const {
        if (!canFinish()) return 0;
        const double left = sweep.curve.enabled && !speedFade ? sweep.duration - sweep.time :
            (static_cast<double>(end) - position) / std::max(.25, lastSpeed);
        return static_cast<int64_t>(std::ceil(std::max(0., left - 1e-7)));
    }

    bool needsInput(int outputFrames) const {
        // The stretcher also needs complete neighbouring grains at up to 2x.
        // A temporary end must never trigger the end-of-track or loop code.
        return growing && (reader.reverse || end - position < 2 * outputFrames + 6144);
    }

    LiveTrim configure(
        const Params& p,
        int64_t a,
        int64_t b,
        bool repeating,
        int64_t tail,
        bool immediate,
        bool moreInput = false,
        int64_t join = 0,
        int64_t skip = 0,
        int64_t heard = -1,
        bool queuedLoop = false
    ) {
        immediate = immediate || !configured;
        const int64_t previousEnd = end;
        const bool cropChanged = start != a || (end != b && !(growing && b > end)) ||
            cutAt != join || cutFrames != skip;
        const TrimWindow before {start, end, cutAt, cutFrames, reader.reverse};
        growing = moreInput;

        start = std::clamp<int64_t>(a, 0, total - 1);
        end = std::clamp<int64_t>(b, start + 1, total);
        cutAt = std::clamp<int64_t>(join, 0, end);
        cutFrames = std::clamp<int64_t>(skip, 0, total - end);
        loop = repeating;
        tailFrames = std::max<int64_t>(0, tail);
        const bool reverse = p[78] > .5;
        const bool live = cropChanged && heard >= 0 && !immediate;
        LiveTrim edit;
        if (live) {
            edit = before.changeTo({start, end, cutAt, cutFrames, reverse}, heard, position,
                tailPosition > 0, queuedLoop);
            if (edit.extend) finished = false;
            // Keep the fractional cursor, overlapping pitch grains and the
            // entire effects chain when only the timeline origin moved.
            position += edit.shift;
            reader.shift(edit.shift);
            oldReader.shift(edit.shift);
        }

        const double speed = clamp(p[0], 0.25, 2.0);
        const double pitchRatio = p[2] > 0.5
            ? std::pow(2.0, clamp(p[1], -24, 12) / 12.0)
            : speed;
        auto curve = SpeedSweep::make(p[82], p[83], p[84], p[85], p[86], SR);
        if (curve.enabled && p[87] > .5) curve.path.build(p.data() + 89, p[88], p[86] > .5, curve.mean);
        const bool sweepChanged = !(sweep.curve == curve);
        if (curve.enabled) {
            if (sweepChanged || immediate || (cropChanged && (!live || edit.shift || before.start != start))) {
                sweep.reset(curve, position - start, end - start);
                sweepFrom = lastSpeed;
                speedFade = (immediate || cropChanged) ? 0 : 1200;
                if (speedFade > 0) sweepTo = curve.joinSpeed(position - start, sweep.time, sweepFrom, speedFade);
            } else if (end != previousEnd) {
                sweep.duration = curve.elapsed(end - start);
            }
        } else if (sweepChanged) {
            sweep.curve = curve;
            speedFade = 0;
            controls[0].set(lastSpeed, true);
        }
        const bool stretch = p[2] > 0.5 && (
            (curve.enabled && curve.span != 0.) ||
            std::abs(pitchRatio - (curve.enabled ? curve.mean : speed)) > 1e-7);
        const int algorithm = std::clamp(static_cast<int>(p[3]), 0, 2);

        if (reader.algorithm != algorithm || reader.independent != stretch || reader.reverse != reverse) {
            if (!immediate) {
                oldReader = reader;
                readerFade = 1200;
            } else {
                readerFade = 0;
            }
            reader.reset();
            reader.algorithm = algorithm;
            reader.independent = stretch;
            reader.reverse = reverse;
        }

        reader.setup(data, start, end, cutAt, cutFrames);
        oldReader.setup(data, start, end, cutAt, cutFrames);

        auto set = [&](int i, double value) { controls[i].set(value, immediate); };

        set(0, speed);
        set(1, p[4] / 100.0);
        set(2, p[5] / 100.0);
        set(3, p[7] * SR / 1000.0);
        set(4, onePole(250.0 + 16000.0 * std::pow(1.0 - p[8] / 100.0, 2.0)));
        set(5, p[9] / 100.0);
        set(6, onePole(p[10]));
        set(7, p[27] > 0.5 ? p[30] / 100.0 : 0.0);
        set(8, p[28] * SR / 1000.0);
        set(9, clamp(p[29] / 100.0, 0, 0.9));
        set(10, p[31]);
        set(11, p[32] / 100.0);
        set(12, p[33] / 100.0);
        set(13, p[16] > 0.5 ? p[18] / 100.0 : 0.0);
        set(14, p[24] > 0.5 ? p[21] / 100.0 : 0);
        set(15, p[25] > 0.5 ? p[22] / 100.0 : 0);
        set(16, p[26] > 0.5 ? p[23] / 100.0 : 0);
        set(17, TAU * clamp(p[17], 0., 60.) * clamp(p[20], -1., 1.) / (60.0 * SR));
        set(19, p[15] / 100.0);
        set(20, onePole(p[12]));
        set(21, p[37]);
        set(22, dbGain(p[38]));
        set(23, 1.0 / std::max(1.0, p[39]) - 1.0);
        set(24, std::exp(-1.0 / (SR * std::max(0.1, p[40]) / 1000)));
        set(25, std::exp(-1.0 / (SR * std::max(1.0, p[41]) / 1000)));
        set(26, dbGain(p[42]));
        set(27, p[43]);
        set(28, dbGain(p[44]));
        set(29, p[45] * SR);
        set(30, p[46] * SR);
        set(31, pitchRatio);
        set(32, p[79] > .5 ? 1.0 : 0.0);
        set(33, clamp(p[80] / 100.0, 0.0, 1.0));
        set(34, clamp(p[81] / 100.0, 0.0, 1.0));

        const auto path = OrbitMotion::make(p[ORBIT_MODE], p[17], p[20], p[ORBIT_ARC], p[ORBIT_HOLD], SR);
        const bool classic = path.mode == OrbitMotion::Classic;
        const double bearing = clamp(p[19], -180., 180.) * PI / 180.;
        set(35, classic ? 0. : 1.);
        if (immediate) {
            angleOffset.set(0., true);
        } else if (!(orbit == path) || (!classic && bearing != controls[18].value)) {
            // Approach the new bearing along the shortest arc. During a drag
            // the next edit starts at the currently audible angle. Limit the
            // correction to two turns/s to avoid a fast pitch bend in the ears.
            const double before = orbit.angle(orbitFrames, phase) + angleOffset.value;
            const double after = path.angle(orbitFrames, phase) + (classic ? 0. : bearing - controls[18].value);
            angleOffset.set(std::remainder(before - after, TAU), true);
            const int duration = static_cast<int>(std::ceil(std::abs(angleOffset.value) * SR / (2. * TAU)));
            angleOffset.set(0., false, std::max(1200, duration));
        }
        controls[18].set(bearing, immediate || !classic);
        orbit = path;

        reverb.configure(p[6]);

        filters[0].set(coefficients(
            p[14] > 0.5 ? FilterType::Bell : FilterType::Shelf,
            p[12],
            p[14] > 0.5 ? p[13] : std::min(p[13], 1.5),
            p[11]
        ), immediate);

        for (int i = 0; i < 10; ++i) {
            const int base = 48 + i * 3;
            filters[i + 1].set(coefficients(
                FilterType::Bell,
                p[base],
                p[base + 2],
                p[47] > 0.5 ? p[base + 1] : 0.0
            ), immediate);
        }

        filters[11].set(coefficients(
            p[34] > 0.5 ? FilterType::HighPass : FilterType::Off,
            p[35], 0.707, 0
        ), immediate);

        filters[12].set(coefficients(
            p[34] > 0.5 ? FilterType::LowPass : FilterType::Off,
            p[36], 0.707, 0
        ), immediate);

        movingCount = 0;

        for (int i = 0; i < static_cast<int>(controls.size()); ++i) {

            currentValues[i] = controls[i].value;

            if (controls[i].remaining > 0) {

                movingControls[movingCount++] = i;
            }
        }

        if (immediate) lastSpeed = curve.enabled ? sweep.speed() : speed;
        configured = true;

        if (edit.seek >= 0) seek(edit.seek);
        else if (position < start || (cropChanged && position >= end)) seek(start);
        else if (cropChanged && !live) {
            reader.reset();
            readerFade = 0;
        }
        return edit;
    }

    void seek(int64_t frame) {
        position = static_cast<double>(std::clamp<int64_t>(frame, start, end - 1));
        speedFade = 0;
        if (sweep.curve.enabled) sweep.seek(position - start);
        lastSpeed = sweep.curve.enabled ? sweep.speed() : controls[0].value;
        const double elapsed = sweep.curve.enabled ? sweep.time :
            (position - start) / std::max(0.25, controls[0].value);
        phase = elapsed * controls[17].value;
        orbitFrames = elapsed;
        angleOffset.set(0., true);
        finished = false;
        tailPosition = 0;
        peak = 0;
        reader.reset();
        readerFade = 0;
        bassL = bassR = 0;
        shadowL = shadowR = 0;
        envelope = 0;
        crushRemaining = 0;
        echoL.clear();
        echoR.clear();
        earL.clear();
        earR.clear();
        reverb.clear();
        for (auto& filter : filters) filter.clear();
    }

    virtual int process(float* output, int count) {
        if (!configured || finished) return 0;

        peak = 0;
        int produced = 0;
        double* const g = currentValues.data();

        for (int i = 0; i < count; ++i) {
            if (finished) break;

            if (movingCount > 0) {

                int index = 0;

                while (index < movingCount) {

                    const int id = movingControls[index];

                    g[id] = controls[id].tick();

                    if (controls[id].remaining == 0) {

                        movingControls[index] =
                            movingControls[--movingCount];

                    } else {

                        ++index;
                    }
                }
            }

            Stereo s {};
            const bool moving = sweep.curve.enabled;
            // Keep the render length independent of floating-point noise near
            // integer cycle boundaries, even after millions of output frames.
            bool atEnd = moving && !speedFade ? sweep.time >= sweep.duration - 1e-7 : position >= end - 1e-7;
            if (atEnd) {
                if (loop) {
                    ++loopIteration;
                    if (moving) {
                        // Start each repeat with the same phase and sample count.
                        position = start;
                        speedFade = 0;
                        sweep.seek(0.);
                    } else {
                        position = start + std::fmod(
                            std::max(0.0, position - end),
                            static_cast<double>(end - start)
                        );
                    }
                    atEnd = false;
                    reader.reset();
                    readerFade = 0;
                    tailPosition = 0;
                } else {
                    if (tailPosition >= tailFrames) {
                        finished = true;
                        break;
                    }
                    ++tailPosition;
                }
            }

            if (!atEnd) {
                double speed = moving ? sweep.speed() : std::max(0.25, g[0]);
                if (speedFade > 0) {
                    const double t = (1200.5 - speedFade) / 1200.;
                    speed = sweepFrom + (sweepTo - sweepFrom) * t * t * (3. - 2. * t);
                }
                lastSpeed = speed;
                s = reader.read(position, speed, g[31]);

                if (readerFade > 0) {
                    const Stereo old = oldReader.read(position, speed, g[31]);
                    double t = 1.0 - readerFade / 1200.0;
                    t = 0.5 - 0.5 * std::cos(PI * t);
                    s = mix(old, s, t);
                    --readerFade;
                }

                double fade = 1.0;
                if (laneB > laneA) {
                    double frame = reader.reverse ? end - 1 - (position - start) : position;
                    if (frame >= cutAt) frame += cutFrames;
                    // Short edge fades avoid hard clicks at a lane-only cut.
                    if (silenceInside) {
                        fade = clamp(std::max(laneA - frame, frame - laneB + 1.) / 96., 0., 1.);
                    } else if (frame < laneA || frame >= laneB) {
                        fade = 0.;
                    } else {
                        const double edge = std::min(96., (laneB - laneA) * .5);
                        if (laneA > 0) fade = std::min(fade, (frame - laneA + 1.) / edge);
                        if (laneB < total) fade = std::min(fade, (laneB - frame) / edge);
                    }
                }
                if (g[29] > 0.0) {
                    const double played = moving ? sweep.time : (position - start) / speed;
                    fade = std::min(fade, played / g[29]);
                }
                if (!growing && g[30] > 0.0) {
                    const double left = moving ? sweep.duration - sweep.time : (end - position) / speed;
                    fade = std::min(fade, std::max(0., left - 1.) / g[30]);
                }
                s.l *= fade;
                s.r *= fade;
                if (!moving) {
                    position += speed;
                } else if (speedFade > 0) {
                    position += speed;
                    sweep.advance();
                    if (--speedFade == 0) sweep.seek(position - start);
                } else {
                    position = start + sweep.advance();
                }
            }

            for (auto& filter : filters) s = filter.process(s);

            if (g[19] > 0.0) {
                bassL += g[20] * (s.l - bassL);
                bassR += g[20] * (s.r - bassR);
                s.l += 0.45 * g[19] * (std::tanh(bassL * 3.0) - bassL);
                s.r += 0.45 * g[19] * (std::tanh(bassR * 3.0) - bassR);
            }

            if (g[11] != 1.0) {
                const double mid = (s.l + s.r) * 0.5;
                const double side = (s.l - s.r) * 0.5 * g[11];
                s.l = mid + side;
                s.r = mid - side;
            }

            if (g[12] > 0.0) s.l *= 1.0 - g[12];
            else if (g[12] < 0.0) s.r *= 1.0 + g[12];

            if (g[7] > 0.0) {
                const double dl = echoL.read(g[8]);
                const double dr = echoR.read(g[8]);
                const double fbL = dl + (dr - dl) * g[10];
                const double fbR = dr + (dl - dr) * g[10];
                echoL.write(s.l + fbL * g[9]);
                echoR.write(s.r + fbR * g[9]);
                echoL.next();
                echoR.next();
                s.l += dl * g[7];
                s.r += dr * g[7];
            }

            if (g[2] > 0.0) {
                const Stereo wet = reverb.process(s, g[3], g[4], g[5], g[6]);
                const double dry = 1.0 - g[2] * 0.48;
                s.l = s.l * dry + wet.l * g[2];
                s.r = s.r * dry + wet.r * g[2];
            }

            if (g[13] > 0.0 && (g[14] != 0 || g[15] != 0 || g[16] != 0)) {
                const double angle = orbit.angle(orbitFrames, phase) + g[18] + angleOffset.value;
                const double x = std::sin(angle) * g[14] * g[13];
                const double y = std::sin(angle * 2 + 0.7) * g[15] * g[13];
                const double z = std::cos(angle) * g[16] * g[13];
                const double back = (std::abs(g[16]) * g[13] - z) * 0.5;
                const double height = (std::abs(g[15]) * g[13] - y) * 0.5;
                const double distance = 1.0 - back * 0.32;
                const double dl = std::max(0.0, x);
                const double dr = std::max(0.0, -x);

                // Narrow the image towards the sides, so even an instrument
                // hard-panned in the original can travel to the opposite ear.
                // Keep some side signal at full depth for antiphase material.
                const double side = std::abs(x);
                const double transfer = .4 * g[35] * side * (2. - side) * (s.l - s.r);
                earL.write(s.l - transfer);
                earR.write(s.r + transfer);
                const double delayL = dl * SR * 0.00065;
                const double delayR = dr * SR * 0.00065;
                double left = earL.read(delayL);
                double right = earR.read(delayR);
                // Rear-only short reflection. At 48 kHz it puts a notch near
                // 6 kHz, distinguishing front and rear even at equal loudness.
                const double rear = g[35] * std::max(0., -z);
                if (rear > 0.) {
                    left += .38 * rear * (earL.read(delayL + 4.) - left);
                    right += .38 * rear * (earR.read(delayR + 4.) - right);
                }
                earL.next();
                earR.next();

                shadowL += 0.36 * (left - shadowL);
                shadowR += 0.36 * (right - shadowR);

                const double shadeL = std::min(
                    0.95, dl * 0.55 + back * 0.39 + height * 0.52
                );
                const double shadeR = std::min(
                    0.95, dr * 0.55 + back * 0.39 + height * 0.52
                );

                s.l = (left + (shadowL - left) * shadeL) *
                    std::sqrt(std::max(0.0, 1 - 0.94 * x)) * distance;
                s.r = (right + (shadowR - right) * shadeR) *
                    std::sqrt(std::max(0.0, 1 + 0.94 * x)) * distance;
            }
            phase += g[17];
            if (std::abs(phase) > TAU * 10) phase = std::fmod(phase, TAU);
            orbitFrames += 1.;
            angleOffset.tick();

            if (g[33] > 0.0) {
                const double drive = 1.0 + g[33] * 5.0;
                const double gain = 1.0 / std::tanh(drive);
                s = mix(s, {std::tanh(s.l * drive) * gain, std::tanh(s.r * drive) * gain}, g[33]);
            }
            if (g[34] > 0.0) {
                if (crushRemaining == 0) {
                    const int bits = 16 - static_cast<int>(13.0 * g[34]);
                    const double scale = (1 << (bits - 1)) - 1.0;
                    crushed = {std::round(clamp(s.l, -1.0, 1.0) * scale) / scale,
                               std::round(clamp(s.r, -1.0, 1.0) * scale) / scale};
                    crushRemaining = 1 + static_cast<int>(23.0 * g[34] * g[34]);
                }
                --crushRemaining;
                s = mix(s, crushed, std::min(1.0, g[34] * 2.0));
            } else {
                crushRemaining = 0;
            }
            if (g[32] == 1.0) std::swap(s.l, s.r);
            else if (g[32] > 0.0) s = mix(s, {s.r, s.l}, g[32]);

            if (g[21] > 0.0) {
                const double level = std::max(std::abs(s.l), std::abs(s.r));
                const double coefficient = level > envelope ? g[24] : g[25];
                envelope = level + (envelope - level) * coefficient;

                double reduction = 1.0;
                if (envelope > g[22]) {
                    reduction = std::pow(
                        envelope / std::max(1e-9, g[22]),
                        g[23]
                    );
                }

                const double gain = 1.0 + g[21] * (reduction * g[26] - 1.0);
                s.l *= gain;
                s.r *= gain;
            }

            s.l *= g[1];
            s.r *= g[1];

            if (g[27] > 0.0) {
                const double level = std::max(std::abs(s.l), std::abs(s.r));
                if (level > g[28]) {
                    const double gain = 1.0 + g[27] * (g[28] / level - 1.0);
                    s.l *= gain;
                    s.r *= gain;
                }
            }

            if (!std::isfinite(s.l)) s.l = 0;
            if (!std::isfinite(s.r)) s.r = 0;

            output[i * 2] = static_cast<float>(s.l);
            output[i * 2 + 1] = static_cast<float>(s.r);

            peak = std::max(peak, std::max(std::abs(s.l), std::abs(s.r)));
            ++produced;
        }

        return produced;
    }
};

} // namespace studio
