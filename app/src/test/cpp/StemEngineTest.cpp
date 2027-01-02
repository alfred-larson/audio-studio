#include "StemEngine.hpp"
#include <cassert>
#include <iostream>
using namespace studio;

int main() {
    constexpr int n = 48173;
    std::array<std::vector<float>, 4> audio;
    StemEngine::Sources sources;
    StemEngine::Settings p{};
    StemEngine::Windows windows{};
    Params clock{};
    clock[0] = 1;
    clock[4] = clock[32] = 100;
    for (int i = 0; i < 4; ++i) {
        audio[i].resize(n*2);
        for (int j = 0; j < n*2; ++j) audio[i][j] = .04f * std::sin(.01*j*(i+1)+.7*i);
        sources[i] = audio[i].data();
        p[i] = clock;
    }
    auto mix = std::make_unique<StemEngine>(sources,n);
    std::vector<float> out(2*(n+1));
    // Render through the same base pointer used by the queue, scan and export.
    Engine& transport = *mix;
    for (int mask = 0; mask < 16; ++mask) {
        mix->setMix(clock,p,windows,mask,0,n,false,0,true,0,0,-1,false);
        mix->seekAll(0);
        assert(transport.process(out.data(),n+1)==n && transport.finished && mix->aligned());
        double peak = 0;
        for (int j = 0; j < 2*n; ++j) {
            float expected = 0;
            for (int i = 0; i < 4; ++i) if (mask & (1<<i)) expected += audio[i][j];
            assert(std::abs(out[j]-expected)<1.e-6);
            peak = std::max(peak,std::abs(double(out[j])));
        }
        assert(mix->peak == peak);
    }
    // An independent inner cut never shifts the rest of the arrangement.
    windows[6]=1000;windows[7]=4000;windows[8]=1;
    mix->setMix(clock,p,windows,4,0,n,false,0,true,0,0,-1,false);
    mix->seekAll(0);
    assert(transport.process(out.data(),n)==n);
    for (int j=0;j<2*n;++j) {
        if (j>=2000 && j<8000) assert(out[j]==0.f);
        if (j>8400) assert(std::abs(out[j]-audio[2][j])<1.e-6);
    }
    for(int i=0;i<4;++i) {
        p[i][1]=i*1.7;p[i][2]=i%2;p[i][78]=i%2;
        p[i][5]=i*12;p[i][6]=1.2;p[i][32]=100;
        p[i][80]=i*2.;
    }
    clock[0]=1.4;
    mix->setMix(clock,p,windows,15,0,n,true,0,true,0,0,-1,false);
    mix->seekAll(0);
    for (int i=0;i<275;++i) {
        if (i%61==0) mix->seekAll(95*i);
        if (i%21==0) {
            clock[82]=i%2;clock[83]=.61;clock[84]=1.48;clock[85]=.9;
            clock[87]=1;clock[88]=3;clock[89]=1.3;clock[90]=.75;clock[91]=1.5;
            clock[0]=i%3==0?.888:1.17;
        }
        p[i%4][4]=50+i%41;
        // Deliberately stale speed values must not escape into the readers.
        p[2][0]=.33; p[3][83]=1.23;
        const int skip=i%51<17 ? 4500 : 0;
        mix->setMix(clock,p,windows,i%16,0,n-skip,true,0,false,skip?8010:0,skip,
            std::max<int64_t>(0,int64_t(mix->position)-32),false);
        assert(transport.process(out.data(),397)==397);
        assert(mix->aligned());
        for(int j=0;j<794;++j) assert(std::isfinite(out[j]));
    }
    mix->seekAll(0);
    for (int i = 0; i < 4; ++i) {
        assert(transport.process(out.data(),n)==n);
        assert(mix->aligned());
    }
    assert(transport.loopIteration>0);
    std::cout<<"Four synchronized readers, all mute/solo masks, trim, effects, speed paths and live changes OK\n";
}
