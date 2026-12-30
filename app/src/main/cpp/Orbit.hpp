#pragma once

#include <algorithm>
#include <cmath>

namespace studio {

// Timings are in audible output frames. A pause is added to each leg, so
// changing the pause never changes the time needed to cover the same arc.
struct OrbitMotion {
    // Keep these values in sync with OrbitMode in Parameters.kt.
    enum Mode { Classic = 0, Circle = 1, Stops = 2, Pendulum = 3 };
    static constexpr double tau = 6.283185307179586476925286766559;
    Mode mode = Classic;
    double cyclesPerFrame = 0.;
    double arc = 0.;
    double travelScale = 1.;

    static OrbitMotion make(double type, double rpm, double direction,
                            double degrees, double pause, int sampleRate) {
        if (sampleRate <= 0 || (type != static_cast<double>(Circle) &&
            type != static_cast<double>(Stops) && type != static_cast<double>(Pendulum))) return {};
        const auto shape = static_cast<Mode>(static_cast<int>(type));
        const double revolutions = std::clamp(rpm, 0., 60.) / 60.;
        const double sign = direction < 0. ? -1. : 1.;
        if (shape == Circle) return {shape, sign * revolutions / sampleRate};
        const double turn = shape == Pendulum ? std::clamp(degrees, 15., 360.) / 360. : .25;
        const double legs = shape == Pendulum ? 2. : 4.;
        // Express the full leg in turns, including the stationary interval.
        // This form also handles 0 RPM without a special-case division.
        const double leg = turn + revolutions * std::clamp(pause, 0., 5.);
        return {shape, revolutions / (leg * legs * sampleRate), sign * tau * turn, leg / turn};
    }

    double angle(double frames, double classic) const {
        if (mode == Classic) return classic;
        const double cycles = frames * cyclesPerFrame;
        const double phase = cycles - std::floor(cycles);
        if (mode == Circle) return tau * phase;
        const double legs = phase * (mode == Pendulum ? 2. : 4.);
        const double leg = std::floor(legs);
        const double t = std::min(1., (legs - leg) * travelScale);
        // Smootherstep has zero speed and acceleration at both ends.
        const double u = t * t * t * (10. + t * (6. * t - 15.));
        if (mode == Pendulum) return arc * (leg < 1. ? u : 1. - u);
        return arc * (leg + u);
    }

    bool operator==(const OrbitMotion& other) const {
        return mode == other.mode && cyclesPerFrame == other.cyclesPerFrame &&
               arc == other.arc && travelScale == other.travelScale;
    }
};

} // namespace studio
