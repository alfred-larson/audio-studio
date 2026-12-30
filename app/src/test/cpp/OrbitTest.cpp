#include "Dsp.hpp"
#include <cassert>
#include <iostream>

using namespace studio;
using Motion = OrbitMotion;
static_assert(ORBIT_MODE == 105 && PARAM_COUNT == 108);

static Params basic(Motion::Mode mode) {
    Params p {};
    p[0] = 1.;
    p[4] = p[32] = 100.;
    p[6] = 3.2;
    p[12] = 90.;
    p[13] = .707;
    p[16] = p[20] = p[24] = p[25] = p[26] = 1.;
    p[17] = 15.;
    p[18] = 85.;
    p[21] = 90.;
    p[22] = 40.;
    p[23] = 70.;
    p[ORBIT_MODE] = mode;
    p[ORBIT_ARC] = 270.;
    p[ORBIT_HOLD] = .5;
    return p;
}

static void checkMotion() {
    for (double direction : {-1., 1.}) {
        const auto circle = Motion::make(Motion::Circle, 15., direction, 0., 0., SR);
        const auto stops = Motion::make(Motion::Stops, 15., direction, 0., .5, SR);
        const auto back = Motion::make(Motion::Pendulum, 15., direction, 270., .5, SR);
        auto expect = [=](Motion m, double sec, double degrees) {
            const double error = m.angle(sec * SR, 0.) - degrees * direction * PI / 180.;
            assert(std::abs(std::remainder(error, TAU)) < 1.e-9);
        };
        for (int i = 0; i < 8; ++i) {
            expect(circle, i, 90. * i);
            expect(stops, 1.5 * i, 90. * i);
            expect(stops, 1.5 * i + .5, 90. * i + 45.);
            expect(stops, 1.5 * i + 1., 90. * (i + 1));
            expect(stops, 1.5 * i + 1.499, 90. * (i + 1));
        }
        expect(back, 0., 0.);
        expect(back, 1.5, 135.);
        expect(back, 3., 270.);
        expect(back, 3.49, 270.);
        expect(back, 5., 135.);
        expect(back, 6.99, 0.);
        expect(back, 7. * 3000 + 1.5, 135.);
        // The last sample before a turnaround and the first after it are
        // effectively stationary, even without any pause.
        const auto turn = Motion::make(Motion::Pendulum, 60., direction, 360., 0., SR);
        expect(turn, 1. - 1. / SR, 360.);
        expect(turn, 1. + 1. / SR, 360.);
        for (auto mode : {Motion::Circle, Motion::Stops, Motion::Pendulum}) {
            expect(Motion::make(mode, 0., direction, 15., 0., SR), 3600., 0.);
        }
    }
}

using Audio = std::vector<float>;
static Audio render(const Audio& source, const Params& p, int block = 512, int skip = 0) {
    const int frames = static_cast<int>(source.size() / 2);
    Engine engine(source.data(), frames);
    engine.configure(p, 0, frames, false, 0, true);
    engine.seek(skip);
    Audio out(2 * (frames - skip));
    for (int i = skip; i < frames; i += block) {
        const int n = std::min(frames - i, block);
        assert(engine.process(out.data() + 2 * (i - skip), n) == n);
    }
    assert(engine.process(out.data(), 1) == 0);
    for (float v : out) assert(std::isfinite(v) && std::abs(v) <= 1.);
    return out;
}

static Audio tone(int hz, int frames, double left = 1., double right = 1.) {
    Audio pcm(frames * 2);
    for (int i = 0; i < frames; ++i) {
        const double s = .25 * std::sin(i * (TAU * hz / SR));
        pcm[2 * i] = static_cast<float>(left * s);
        pcm[2 * i + 1] = static_cast<float>(right * s);
    }
    return pcm;
}

static double rms(const Audio& signal, int sample, int channel) {
    double sum = 0.;
    for (int i = sample; i < sample + 960; ++i) {
        const double v = signal[2 * i + channel];
        sum += v * v;
    }
    return std::sqrt(sum / 960.);
}

static void checkSpace() {
    DelayLine ear(SR / 200);
    ear.write(.25);
    assert(ear.read(1.e-15) == .25);
    auto p = basic(Motion::Circle);
    // At 15 RPM the source is on the right at 1 s and on the left at 3 s.
    // The test input contains no samples in the destination channel.
    for (int ear : {0, 1}) {
        const auto monoSide = tone(1000, 4 * SR, 1 - ear, ear);
        const auto moved = render(monoSide, p);
        const int sample = (ear ? 3 : 1) * SR - 480;
        const double far = rms(moved, sample, ear);
        const double near = rms(moved, sample, 1 - ear);
        assert(near > 1.3 * far);
        auto old = basic(Motion::Classic);
        assert(rms(render(monoSide, old), sample, 1 - ear) == 0.);
    }
    const auto anti = render(tone(1000, 2 * SR, 1., -1.), p);
    assert(rms(anti, SR - 480, 1) > .02);
    // Normalize out the change of level: the rear notch must affect mostly
    // upper frequencies and be distinguishable from the old rendering.
    auto response = [&](int hz, double bearing, Motion::Mode mode) {
        auto q = basic(mode);
        q[17] = 0.;
        q[19] = bearing;
        return rms(render(tone(hz, 1920), q), 960, 0);
    };
    auto rearColour = [&](Motion::Mode m) {
        return (response(6000, 180., m) / response(6000, 0., m)) /
               (response(250, 180., m) / response(250, 0., m));
    };
    assert(rearColour(Motion::Circle) < .6 * rearColour(Motion::Classic));
    // A lateral impulse reaches the near ear first. With X at full
    // strength the opposite ear follows 0.65 ms (31.2 frames) later.
    Audio impulse(SR / 10 * 2);
    impulse[0] = impulse[1] = .5f;
    p[17] = 0.;
    p[18] = p[21] = 100.;
    p[19] = 90.;
    auto ir = render(impulse, p);
    assert(ir[1] > .2f && ir[62] > .01f);
    for (int i = 0; i < 31; ++i) assert(ir[2 * i] == 0.f);
}

static void checkEngine() {
    const auto pcm = tone(750, 3 * SR, 1., .42);
    for (auto mode : {Motion::Classic, Motion::Circle, Motion::Stops, Motion::Pendulum}) {
        auto p = basic(mode);
        p[17] = 58.2;
        p[19] = -72.;
        p[20] = -1.;
        const auto whole = render(pcm, p, 4096);
        assert(whole == render(pcm, p, 53));
        for (int skip : {193, SR - 1782, SR * 2 + 77}) {
            const auto part = render(pcm, p, 251, skip);
            // Discard the short delay and low-pass history cleared on seek.
            for (size_t i = 512; i < part.size(); ++i)
                assert(std::abs(part[i] - whole[2 * skip + i]) < 1.e-6f);
        }
        p[16] = 0.;
        assert(render(pcm, p) == pcm);
        p[16] = 1.;
        p[24] = p[25] = p[26] = 0.;
        assert(render(pcm, p) == pcm);
    }
    // Constant input exposes jumps on a mode, speed or direction change.
    Audio flat(2 * SR, .21f);
    Engine live(flat.data(), SR);
    auto p = basic(Motion::Circle);
    live.configure(p, 0, SR, true, 0, true);
    Audio previous(2), out(2);
    double jump = 0.;
    for (int i = 0; i < 2 * SR; ++i) {
        if (i % 817 == 0) {
            p[ORBIT_MODE] = (i / 817) % 4;
            p[17] = (i % 57) + 1;
            p[20] = i % 3 ? 1. : -1.;
            live.configure(p, 0, SR, true, 0, false);
        }
        assert(live.process(out.data(), 1) == 1);
        if (i > 512) for (int ch = 0; ch < 2; ++ch)
            jump = std::max(jump, std::abs(static_cast<double>(out[ch] - previous[ch])));
        previous.swap(out);
    }
    assert(jump < .0001);

    // Moving from -179° to +179° must go through the back by 2°.
    // A linear slider sweep through 0° would briefly send the sound in front.
    p = basic(Motion::Circle);
    p[17] = 0.;
    p[19] = -179.;
    live.configure(p, 0, SR, true, 0, true);
    live.seek(0);
    Audio block(2 * 1600);
    assert(live.process(block.data(), 1600) == 1600);
    p[19] = 179.;
    live.configure(p, 0, SR, true, 0, false);
    assert(live.process(block.data(), 1600) == 1600);
    for (int i = 0; i < 1600; ++i) assert(std::abs(block[2 * i] - block[2 * i + 1]) < .003);
}

int main() {
    checkMotion();
    checkSpace();
    checkEngine();
    std::cout << "8D circle, holds, pendulum, stereo transfer, rear colour, seek and live changes OK\n";
}
