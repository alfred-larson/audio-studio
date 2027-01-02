// Bad Trip. One fullscreen pass, no images or frame history.
// t is a closed turn. Integer windings keep each scene seamless on repeat.
uniform float uNight;
const vec3 ink = vec3(.018,.013,.052);

vec3 neon(float h) {
    vec3 c = abs(fract(h + vec3(0., 2./3., 1./3.)) * 6. - 3.);
    // The other channels read 1 at a primary. Start the ramp there so
    // saturated red, green and blue last as long as the secondary hues.
    c = clamp(c - 1., 0., 1.);
    return .058 + 1.32 * c * (.77 + .23*c);
}

float fill(float d, float aa) {
    return 1. - smoothstep(-aa, aa, d);
}

float shine(float d, float width) {
    float x = d / width;
    return 1. / (1. + x*x);
}

float key(vec2 p) {
    vec3 x = fract(p.xyx * vec3(.1031,.1030,.0973));
    x += dot(x, x.yzx+33.33);
    return fract((x.x+x.y)*x.z);
}

// Curved sheets of light. Frequencies are slightly detuned so the front
// and back weave through one another without a regular stripe pattern.
vec3 filament(float d, float h, float width, float aa) {
    float k = d/width;
    float hue = h + .21*k;
    vec3 tint = neon(hue);
    float spread = shine(k,1.3);
    float bright = shine(k+.18,.22);
    float thread = .5+.5*sin(24.*k+TWO_PI*h);
    thread *= thread;
    float rim = fill(abs(k-.76)-.04, aa/width);
    return tint * (spread*(.33+.33*thread)+bright*.66) + .40*bright*bright
        + neon(hue+.18)*(.54*rim+.36*shine(k-.77,.24));
}

vec3 flare(vec2 p, float t, float h, float px) {
    vec2 q = rotate(p,.46+.27*sin(3.*t));
    q += .18*sin(3.1*q.yx+vec2(4.,-6.)*t);
    float a = q.x*.89 + .29*sin(q.y*5.1-7.*t) + .08*cos(7.*q.x+3.*t);
    float b = q.y + .22*cos(4.7*q.x+5.*t) - .12*sin(4.*q.y-3.*t);
    float u = sin(4.1*a + 1.48*cos(3.*b+4.*t));
    float v = sin(3.85*b + 1.27*sin(3.3*a+6.*t));
    float l = sin(5.*a+3.3*b-1.21*u+6.*t);
    vec3 base = ink + .10*neon(h+.27*a-.17*b);
    base += filament(u, h + .37*b - .11*v, .255+.089*v+.033*uBeat, px*6.);
    base += .85*filament(v, .71 - h + .42*a + .12*l, .152+.07*u, px*6.);
    float spark = shine(l,.071)*shine(u,.39);
    return base + neon(h-.25+.44*v)*.63*shine(l,.034) + vec3(.74,.91,1.)*spark;
}

// Two moving swirls pull a continuous layer of coloured enamel in
// different directions. The normal drives a second iridescent reflection.
vec3 acid(vec2 p, float t, float h, float px) {
    vec2 q = rotate(p,.37*sin(2.*t)) * 2.76;
    vec2 v = q - vec2(.81*sin(t*3.),1.22*cos(t*4.));
    q += rotate(v, 5.6/(1.+1.58*dot(v,v))) - v;
    v = q + vec2(.92*cos(t*2.),1.57*sin(t*3.));
    q += rotate(v, -6.6/(1.+1.17*dot(v,v))) - v;
    q += .63*sin(1.53*q.yx+vec2(-3.,5.)*t);
    q += .22*cos(2.4*q.yx+vec2(7.,-3.)*t);
    float z = .49*sin(q.x*2.24+4.*t) + .36*cos(q.y*2.67-4.*t)
        + .22*cos(2.79*q.x-2.1*q.y+6.*t);
    vec2 grad = vec2(dFdx(z),dFdy(z));
    float aa = max(length(grad),px);
    vec3 n = normalize(vec3(grad,px*6.));
    float lift = dot(n,vec3(.6,.71,.37));
    float ripples = z*3.88-.27*sin(7.*t+q.y);
    float seam = abs(fract(ripples)-.5);
    float veins = fill(seam-.056, min(.22,2.6*aa));
    float mixHue = .28*q.x - .21*q.y + h + .22*lift;
    vec3 dye = neon(mixHue+.19*z);
    vec3 foil = neon(.19*q.y-.14*q.x-.5*h+.43*lift);
    vec3 base = mix(ink+.12*dye, dye*(.65+.29*lift), smoothstep(-.25,.15,z));
    base = mix(base,foil,.85*shine(z+.14,.088));
    base += foil*veins*.61 + .5*vec3(1.,.75,.97)*smoothstep(.87,1.,lift);
    return base * (1.-.91*fill(abs(z-.26)-.034, aa));
}

// Walk along the width of a twisting ribbon. The narrow highlight moves
// from edge to edge as the visible face flips towards the light.
vec4 silk(float x, float width, float turn, float h, float px) {
    float s = x/width;
    float light = .5+.5*cos(3.9*s+turn);
    float rim = shine(abs(s)-.95,.062);
    float spine = shine(s-.46*sin(turn),.085);
    float groove = .5+.5*cos(21.*s+turn);
    vec3 face = neon(h+.23*s+.12*light);
    vec3 back = neon(.38-h-.21*s);
    vec3 color = mix(back,face,smoothstep(-.19,.19,cos(turn)+.66*s));
    color *= .27+.69*light+.19*groove*groove;
    color += .45*rim+.52*spine + back*.36*shine(s+.67,.048);
    return vec4(color,fill(abs(x)-width,px*1.8));
}

vec3 orbit(vec2 p, float t, float h, float px) {
    vec2 q = rotate(p,-.38+.41*sin(t*2.));
    q.x += .156*sin(q.y*4.31+t*3.)+.053*cos(q.y*9.8-6.*t);
    float s = q.y*5.82 + 6.*t + .58*sin(4.*t+q.y*3.7) + .54*q.x;
    float flutter = sin(9.*q.y-8.*t);
    float bend = (.26+.055*flutter+.026*uAudio.x)*sin(s);
    float depth = cos(s);
    float twist = 7.*q.y-7.*t;
    float a = q.x-bend;
    float b = q.x+bend;
    float wa = .03+.124*abs(cos(twist+.73*sin(s)));
    float wb = .03+.127*abs(sin(twist+.33*cos(s)));
    float hue = h+.52*q.y+.14*flutter;
    vec4 front = silk(a,wa,twist,hue,px);
    vec4 back = silk(b,wb,twist+2.5,.73-h+.43*q.y,px);
    vec3 base = ink + .15*front.rgb*shine(a,.26) + .2*back.rgb*shine(b,.23);
    float chord = .53*cos(s*.5+t*2.)+.12*sin(q.y*5.+t*4.);
    float arc = abs(q.x-chord);
    base += neon(hue+.4)*(.79*shine(arc,.005)+.23*shine(arc,.023));
    vec2 bead = vec2(arc,(fract(13.*q.y+12.*t/TWO_PI)-.5)*.077);
    base += neon(.3-h+.23*q.y)*fill(length(bead)-.017,px*1.5);
    vec3 layerA = mix(mix(base,back.rgb*.64,back.a),front.rgb,front.a);
    vec3 layerB = mix(mix(base,front.rgb*.64,front.a),back.rgb,back.a);
    return mix(layerB,layerA,smoothstep(-.27,.27,depth));
}

// Fragmented diffraction. Stretch the space around the tear before
// splitting three narrow contours, keeping the bodies of the shards solid.
vec3 glitch(vec2 p, float t, float h, float px) {
    vec2 q = p * (1. + .12*dot(p,p));
    float gate = smoothstep(.66,1.,sin(7.3*q.y-11.*t));
    float k = key(vec2(floor(q.y*39.),.4));
    q.x += gate * (.18*k-.09);
    q = rotate(q,.34+.59*sin(2.*t));
    q += .17*sin(q.yx*3.2+vec2(5.,-3.)*t);
    vec3 plane = vec3(dot(q,vec2(1.7,.2)), dot(q,vec2(-.43,1.1)), dot(q,vec2(.64,.77)));
    plane += .124*sin(plane.zxy*4.1+vec3(4.,-5.,2.)*t);
    plane += vec3(4.,-3.,6.)*t/TWO_PI;
    vec3 cut = abs(fract(plane)-.5);
    float face = max(cut.x, max(cut.y,cut.z));
    float split = cut.x+cut.y+cut.z - 2.*face;
    float arc = abs(split+.11) - .06;
    float edge = min(abs(face-.43),abs(split-.15));
    float aa = max(px,.55*fwidth(split));
    float tilt = .15*sin(plane.z*TWO_PI+4.*t)+.21*sin(plane.x*TWO_PI);
    float tone = h+.37*q.y+.23*q.x+.36*sign(cut.x-face+.001)+tilt;
    vec3 pigment = neon(tone);
    vec3 fire = neon(.25-h+tilt+.61*face);
    vec3 col = mix(ink + .10*fire, pigment*(.23+1.2*split), smoothstep(-.05,.015,split));
    col = mix(col,fire*.80,fill(arc,aa));
    float disp = .015+.038*gate+.017*uBeat;
    vec3 lines = abs(vec3(edge)-vec3(.09,.93,1.83)*disp);
    col += (1.-smoothstep(vec3(.004),vec3(.009+aa),lines))*.78;
    col += .51*fire*shine(edge,.024);
    float slit = abs(fract(36.*q.y+5.*t/TWO_PI)-.5);
    col *= 1.-.55*gate*fill(slit-.22,min(.22,px*32.));
    return col;
}

// A moving off-axis tunnel. The phase gradient softens fine filaments
// near the vanishing point instead of letting them break into stray pixels.
vec3 vortex(vec2 p, float t, float h, float px) {
    vec2 q = p + vec2(.245*sin(3.*t),.30*cos(t*4.));
    q += vec2(.09,.08)*sin(q.yx*5.+vec2(4.,-6.)*t);
    float r = length(q);
    float a = atan(q.y,q.x+.00001);
    float depth = log(1.+4.8*r);
    float spin = a - depth*2.37 + 4.*t + .51*sin(3.*a+4.*depth-3.*t);
    float arms = 4.*spin+.85*sin(3.*spin-6.*t)+.91*cos(a + depth*8.+2.*t);
    float f = sin(arms);
    float waves = 14.*depth - 19.*t+1.42*cos(3.*a-3.*t);
    float ring = sin(waves);
    float aa = clamp(.55*fwidth(f),px,.45);
    float hue = h + .32*depth + .27*sin(2.*spin-7.*t) + .18*f;
    vec3 body = neon(hue);
    vec3 caustic = neon(.56 - h - .52*depth + .25*ring);
    float streak = shine(f,.074+aa*.42);
    float highlight = shine(ring+.24*f,.117);
    float petals = smoothstep(-.13,.26,f-.27*ring);
    vec3 col = ink + body*(.086+petals*(.52+.24*ring));
    col = mix(col, caustic, .77*fill(abs(f+.51)-.16,aa));
    col += body*.44*highlight + (caustic*.83+.35)*streak;
    float shade = .26 + .74*smoothstep(-.85,.5,cos(2.*a-7.*depth+6.*t));
    return col * mix(shade,1.,streak) * smoothstep(.017,.14,r);
}

// Independent dust, glints and flying slivers carry across the transitions.
// The cell key repeats after one turn, even for negative clock values.
vec3 sparks(vec2 p, float t, float h, float px) {
    vec2 q = (p + .073*sin(p.yx*3. + vec2(3.,5.)*t)) * 6.3 + vec2(11.,-9.)*t/TWO_PI;
    float k = key(mod(floor(q),vec2(11.,9.)));
    vec2 v = fract(q)-.5-.19*sin(vec2(47.,121.)*k+vec2(3.,-4.)*t);
    float twinkle = .5+.5*sin(t*16.+k*94.);
    vec2 g = abs(rotate(v,t*4.+k*29.));
    float point = min(g.x,g.y)*3.5+max(g.x,g.y);
    float shard = g.x*4. + g.y;
    float dust = length(g)*2.76;
    float d = k < .21 ? shard : (k < .48 ? point : dust);
    float size = .067+.08*twinkle+.042*uAudio.z;
    float amount = fill(d-size,min(.11,px*15.)) + shine(length(g),.068)*.23;
    return (neon(h+k*.8)+.22) * amount * (.25+.75*twinkle);
}

void mainImage(out vec4 fragColor, vec2 fragCoord) {
    float px = uParams.y / min(iResolution.x,iResolution.y);
    vec2 p = (fragCoord-.5*iResolution) * px;
    float t = iTime/6. + uParams.w;
    float time = 40.*fract(t/TWO_PI);
    float h = 30.*t/TWO_PI + .094*sin(13.*t) + .065*uAudio.y + .044*uBeat;
    float mode = uParams.x;
    float exposure = 1.;
    if (mode < .5) {
        // Twist the outgoing scene into a current of light. This also
        // joins the last scene to the first without a second render target.
        vec2 range;
        if (time < 7.) { mode = 1.; range = vec2(0.,7.); }
        else if (time < 15.) { mode = 2.; range = vec2(7.,15.); }
        else if (time < 23.) { mode = 3.; range = vec2(15.,23.); }
        else if (time < 31.) { mode = 4.; range = vec2(23.,31.); }
        else { mode = 5.; range = vec2(31.,40.); }
        float edge = min(time-range.x,range.y-time);
        exposure = smoothstep(0.,.57,edge);
        p = rotate(p,.91*(1.-smoothstep(0.,.85,edge))/(1.+2.*dot(p,p)));
    }
    vec3 scene;
    if (mode < 1.5) scene = flare(p,t,h,px);
    else if (mode < 2.5) scene = acid(p,t,h,px);
    else if (mode < 3.5) scene = orbit(p,t,h,px);
    else if (mode < 4.5) scene = glitch(p,t,h,px);
    else scene = vortex(p,t,h,px);

    if (exposure < 1.) {
        float d = p.x+.27*sin(5.*p.y+11.*t)+.09*cos(8.*p.x-6.*t);
        vec3 stream = ink + .15*neon(h+.34*p.y);
        stream += filament(d,h+.27*p.y,.083+.022*uAudio.x,px);
        scene = mix(stream,scene,exposure);
    }
    vec3 col = scene + sparks(p,t,h,px);
    if (uNight < .5) {
        float level = max(col.r,max(col.g,col.b));
        col = mix(vec3(1.32,1.25,1.43),col,.96*smoothstep(.13,.89,level));
    }
    fragColor = vec4(col*uParams.z,1.);
}
