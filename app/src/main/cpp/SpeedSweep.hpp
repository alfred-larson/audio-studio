#pragma once

#include <algorithm>
#include <cmath>
#include "SpeedPath.hpp"

namespace studio {

// The speed is periodic in *output* (audible) time. For a full turn u,
// v(u) = mean + span · cos(u) · (1 + hold · sin²(u)).
// A hold of 1/2 flattens both extrema while keeping the same cycle length.
// The integral maps output frames to input frames without Euler drift. Invert
// only at a seek or edit, never by scanning from the start of the track.
struct SpeedSweep {
    static constexpr double tau = 6.283185307179586476925286766559;
    bool enabled = false;
    double mean = 1.0;
    double span = 0.0;
    double period = 1.0;
    double hold = 0.0;
    SpeedPath path {};

    static SpeedSweep make(double enable, double a, double b, double seconds, double held, int sampleRate) {
        if (!(enable > 0.5)) return {};
        a = std::clamp(a, .25, 2.);
        b = std::clamp(b, .25, 2.);
        return {true, (a + b) * .5, (a - b) * .5,
                std::clamp(seconds, .5, 60.) * sampleRate, held > .5 ? .5 : 0.};
    }

    bool operator==(const SpeedSweep& s) const {
        return enabled == s.enabled && mean == s.mean && span == s.span &&
               period == s.period && hold == s.hold && path == s.path;
    }

    double rate(double time) const {
        if (path.enabled()) return path.speed(time, period);
        const double theta = tau * time / period;
        const double s = std::sin(theta);
        return mean + span * std::cos(theta) * (1. + hold * s * s);
    }

    double distance(double outputFrames) const {
        if (path.enabled()) return path.distance(outputFrames, period, mean);
        const double s = std::sin(tau * (outputFrames / period));
        return mean * outputFrames + span * (period / tau) * s * (1. + hold / 3. * s * s);
    }

    double elapsed(double sourceFrames) const {
        if (sourceFrames <= 0.) return 0.;
        if (!path.enabled() && span == 0.) return sourceFrames / mean;
        const double oneTurn = mean * period;
        const double turns = std::floor(sourceFrames / oneTurn);
        const double target = sourceFrames - turns * oneTurn;
        if (target <= 0.) return turns * period;
        double low = 0., high = period;
        for (int i = 0; i < 50; ++i) {
            const double mid = .5 * (low + high);
            if (distance(mid) < target) low = mid;
            else high = mid;
        }
        return turns * period + .5 * (low + high);
    }

    // Find a speed on the new curve at which a symmetric 25 ms transition
    // will land exactly on that curve. Simply re-phasing after blending
    // creates a second, audible pitch step on fast, deep sweeps.
    double joinSpeed(double source, double time, double initial, int frames) const {
        if (!path.enabled() && span == 0.) return mean;
        double low = time, high = time + frames * 8.;
        double rate = mean;
        for (int i = 0; i < 38; ++i) {
            const double mid = (low + high) * .5;
            rate = this->rate(mid);
            const double target = source + frames * .5 * (initial + rate);
            if (distance(mid) < target) low = mid;
            else high = mid;
        }
        return rate;
    }
};

// A recurrence removes trig functions from the hot path. Re-anchor every
// 1024 samples to avoid numerical drift during long takes and offline renders.
class SweepClock {
    double sinP = 0., cosP = 1.;
    double sinStep = 0., cosStep = 1.;
    double angle = 0., factor = 0.;
    int steps = 0;

    void align() {
        const double phase = angle * time;
        sinP = std::sin(phase);
        cosP = std::cos(phase);
        steps = 0;
    }

public:
    SpeedSweep curve;
    double time = 0.;
    double duration = 0.;

    void seek(double source) {
        time = curve.elapsed(source);
        if (!curve.path.enabled()) align();
    }

    void reset(const SpeedSweep& next, double source, double length) {
        curve = next;
        if (!curve.path.enabled()) {
            angle = SpeedSweep::tau / curve.period;
            factor = curve.span / angle;
            cosStep = std::cos(angle);
            sinStep = std::sin(angle);
        }
        duration = curve.elapsed(length);
        seek(source);
    }

    inline double speed() const {
        if (curve.path.enabled()) return curve.path.speed(time, curve.period);
        return curve.mean + curve.span * cosP * (1. + curve.hold * sinP * sinP);
    }

    inline double advance() {
        time += 1.;
        if (curve.path.enabled()) return curve.path.distance(time, curve.period, curve.mean);
        if (++steps == 1024) {
            align();
        } else {
            const double c = cosP;
            cosP = c * cosStep - sinP * sinStep;
            sinP = sinP * cosStep + c * sinStep;
        }
        return curve.mean * time + factor * sinP * (1. + curve.hold / 3. * sinP * sinP);
    }
};

} // namespace studio
