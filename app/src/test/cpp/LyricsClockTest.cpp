#include "Dsp.hpp"
#include <cassert>
#include <iostream>
using namespace studio;

int main() {
    std::vector<float> pcm(2 * SR * 5);
    std::vector<float> output(2 * SR);
    for (double speed : {.25, .75, 1., 1.5, 2.}) {
        for (int independent : {0, 1}) {
            Engine engine(pcm.data(), SR * 5);
            Params params{};
            params[0] = speed;
            params[2] = independent;
            params[4] = params[32] = 100;
            params[6] = 3.2;
            params[12] = 90.;
            params[13] = .707;
            engine.configure(params, SR, 5 * SR, false, 0, true);
            engine.seek(SR);
            for (int i = 0; i < SR / 240; ++i) engine.process(output.data(), 240);
            assert(std::abs(engine.position - SR * (1. + speed)) < 1.);
        }
    }
    std::cout << "Source clock follows speed with and without independent pitch\n";
}
