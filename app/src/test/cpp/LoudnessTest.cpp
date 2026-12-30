#include "Loudness.hpp"

#include <cassert>
#include <cstdio>

using studio::Loudness;

namespace {
constexpr int rate = 48000;
constexpr double tau = 6.283185307179586;
using Audio = std::vector<float>;
using Report = std::vector<double>;

Audio tone(double hz, double left, double right, int frames = 4 * rate, double phase = 0) {
    Audio samples(2 * frames);
    for (int i = 0; i < frames; ++i) {
        const double value = std::sin(i * (tau * hz / rate) + phase);
        samples[2*i] = static_cast<float>(left * value);
        samples[2*i+1] = static_cast<float>(right * value);
    }
    return samples;
}

Report measure(const Audio& audio, int stride = 4096) {
    Loudness loudness;
    int frames = static_cast<int>(audio.size() / 2);
    for (int i = 0; i < frames; i += stride) {
        bool ok = loudness.process(audio.data() + 2*i, std::min(frames - i, stride));
        assert(ok);
    }
    const auto report = loudness.report();
    assert(report[0] == frames);
    assert(report.size() == 11u + std::clamp(frames / 4800 - 3, 0, 180));
    assert(report[3] >= report[2]);
    assert(report[10] >= 0 && report[10] < frames);
    return report;
}

void near(double actual, double expected, double tolerance) {
    if (!(std::abs(actual - expected) < tolerance)) {
        std::fprintf(stderr, "expected %f +/- %f, got %f\n", expected, tolerance, actual);
        std::abort();
    }
}

bool absent(double value) { return std::isinf(value) && value < 0; }
}

int main() {
    Loudness empty;
    assert(empty.report().empty());
    assert(!empty.process(nullptr, 1));
    float bad[] = {0, 1, std::numeric_limits<float>::infinity(), 0};
    assert(!empty.process(bad, 2));
    bad[2] = std::numeric_limits<float>::quiet_NaN();
    assert(!empty.process(bad, 2));

    auto silence = measure(Audio(rate * 6));
    for (int col : {1,2,3,4,5,7,8,11}) assert(absent(silence[col]));
    assert(std::isnan(silence[6]));
    assert(silence[9] == 0);

    auto single = measure(Audio {0, -2});
    assert(single[9] == 1 && single[10] == 0);
    near(single[2], 6.0206, .0001);
    auto shortClip = measure(tone(997, .8, -.5, 19199));
    assert(absent(shortClip[1]) && absent(shortClip[7]) && absent(shortClip[8]));
    assert(shortClip.size() == 11);
    auto full = measure(tone(997, .8, -.5, 19200));
    assert(full[1] == full[7] && full[7] == full[11] && absent(full[8]));
    auto small = measure(tone(997, .0001, .0001));
    assert(absent(small[1]) && small[7] < -70 && std::isfinite(small[7]));

    auto mono = measure(tone(997, 1, 0));
    near(mono[1], -3.01, .05);
    near(mono[2], 0, .0001);
    near(mono[3], 0, .18);
    near(mono[4], -3.0103, .0001);
    assert(absent(mono[5]) && std::isnan(mono[6]));
    auto dual = measure(tone(997, .5, .5));
    near(dual[1], mono[1] - 3.0103, .0001);
    near(dual[2], -6.0206, .001);
    near(dual[6], 1, .0001);
    assert(dual[7] >= dual[1] && dual[8] <= dual[7]);
    auto flipped = measure(tone(997, .5, -.5));
    near(flipped[1], dual[1], .0001);
    near(flipped[6], -1, .0001);
    assert(flipped[9] == 0);
    auto clipped = measure(tone(12000, 1.2, -1.2, rate));
    assert(clipped[9] == rate / 2 && clipped[10] == 1);
    auto intersample = measure(tone(12000, 1.1, 1.1, rate, tau/8));
    assert(intersample[9] == 0 && intersample[2] < -2 && intersample[3] > .25);

    // Low-level portions below the relative gate do not dilute the result.
    auto input = tone(997, .5, -.5, 10 * rate);
    const auto low = tone(997, .003, -.003, 15 * rate);
    input.insert(input.end(), low.begin(), low.end());
    auto combined = measure(input);
    near(combined[1], dual[1], .12);
    assert(combined.size() == 191);
    assert(combined == measure(input, 8192));
    assert(combined == measure(input, 541));
    assert(combined == measure(input, 1));
    auto transients = Audio(rate);
    transients[rate-1] = 1.01f;
    transients[0] = -.55f;
    auto impulse = measure(transients);
    assert(impulse[10] == rate/2 - 1 && impulse[9] == 1);
    near(impulse[3], 20 * std::log10(1.01), .001);
    std::puts("LUFS gates, 400 ms and 3 s, stereo phase, oversampled peaks, tail, clipping, limits and 4 chunk sizes OK");
}
