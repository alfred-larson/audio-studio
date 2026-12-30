#pragma once

#include <algorithm>
#include <array>
#include <cmath>

namespace studio {

// Closed monotone Hermite path. Each segment stores its integral from the
// beginning of the cycle, so rendering and seeking require no accumulated sum.
class SpeedPath {
    struct Segment {
        double offset, a, b, c, d;
        double value(double t) const { return a + t * (b + t * (c + t * d)); }
        double area(double t) const {
            return offset + t * (a + t * (.5 * b + t * (c / 3. + t * (.25 * d))));
        }
    };
public:
    static constexpr int maxPoints = 16;

private:
    std::array<Segment, maxPoints> segments {};
    int count = 0;

public:
    bool enabled() const { return count > 0; }

    bool operator==(const SpeedPath& other) const {
        if (count != other.count) return false;
        // Hold and period are compared by the parent clock.
        for (int i = 0; i < count; ++i) if (segments[i].a != other.segments[i].a) return false;
        return true;
    }

    bool build(const double* points, double length, bool held, double& mean) {
        count = 0;
        if (points == nullptr ||
            !(length == 4. || length == 6. || length == 8. || length == 12. || length == 16.)) return false;
        const int n = static_cast<int>(length);
        double total = 0.;
        for (int i = 0; i < n; ++i) {
            if (!(points[i] >= .25 && points[i] <= 2.)) return false;
            total += points[i];
        }
        auto slope = [&](int i) {
            if (held) return 0.;
            const double left = points[i] - points[(i + n - 1) % n];
            const double right = points[(i + 1) % n] - points[i];
            return left * right <= 0. ? 0. : 2. * left * right / (left + right);
        };
        double offset = 0.;
        for (int i = 0; i < n; ++i) {
            const int j = (i + 1) % n;
            const double delta = points[j] - points[i];
            const double before = slope(i), after = slope(j);
            segments[i] = {offset, points[i], before, 3. * delta - 2. * before - after,
                           before + after - 2. * delta};
            offset = segments[i].area(1.);
        }
        // The slope terms cancel around the cycle.
        mean = total / n;
        count = n;
        return true;
    }

    inline double speed(double time, double period) const {
        const double cycles = time / period;
        const double x = (cycles - std::floor(cycles)) * count;
        const int i = std::min(static_cast<int>(x), count - 1);
        return std::clamp(segments[i].value(x - i), .25, 2.);
    }

    inline double distance(double time, double period, double mean) const {
        const double cycles = std::floor(time / period);
        const double x = std::clamp((time - cycles * period) * count / period, 0., double(count));
        const int i = std::min(static_cast<int>(x), count - 1);
        return cycles * (period * mean) + (period / count) * segments[i].area(x - i);
    }
};

} // namespace studio
