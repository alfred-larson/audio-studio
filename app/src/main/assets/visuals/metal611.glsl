// Paper Shaders, Liquid Metal + shader-utils.ts (Apache-2.0).
// Modified: keep the full-canvas path, remove image/shape sampling, use
// a vectorized stripe function and add DSP displacement and spectral finishes.
// Simplex noise: Ashima Arts / Stefan Gustavson (MIT).
vec3 permute(vec3 x) { return mod(((x * 34.0) + 1.0) * x, 289.0); }
float snoise(vec2 v) {
    const vec4 C = vec4(.211324865405187, .366025403784439,
                         -.577350269189626, .024390243902439);
    vec2 i = floor(v + dot(v, C.yy));
    vec2 x0 = v - i + dot(i, C.xx);
    vec2 i1 = x0.x > x0.y ? vec2(1., 0.) : vec2(0., 1.);
    vec4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod(i, 289.);
    vec3 p = permute(permute(i.y + vec3(0., i1.y, 1.)) + i.x + vec3(0., i1.x, 1.));
    vec3 m = max(.5 - vec3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.);
    m *= m;
    m *= m;
    vec3 x = 2. * fract(p * C.www) - 1.;
    vec3 h = abs(x) - .5;
    vec3 ox = floor(x + .5);
    vec3 a0 = x - ox;
    m *= 1.79284291400159 - .85373472095314 * (a0 * a0 + h * h);
    vec3 g;
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130. * dot(m, g);
}

vec3 getColorChanges(vec3 p, vec3 w, float bump, float blur) {
    vec3 low = vec3(.075, .085, .135);
    vec3 high = vec3(.98, .98, 1.);
    vec3 ch = mix(low, high, smoothstep(0., 2. * blur, p));
    ch = mix(ch, low, smoothstep(w.x, w.x + 2. * blur, p));
    float border = w.x + .4 * (1. - bump) * w.y;
    ch = mix(ch, high, smoothstep(border, border + 2. * blur, p));
    border = w.x + .5 * (1. - bump) * w.y;
    ch = mix(ch, low, smoothstep(border, border + 2. * blur, p));
    border = w.x + w.y;
    ch = mix(ch, high, smoothstep(border, border + 2. * blur, p));
    vec3 grad = mix(high, low, smoothstep(0., 1., (p - border) / w.z));
    return mix(ch, grad, smoothstep(border, border + .5 * blur, p));
}

void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    float t = .3 * (iTime + 2.8);
    vec2 v = fragCoord / iResolution - .5;
    vec2 uv = v * iResolution / max(iResolution.x, iResolution.y);
    float angle = radians(70. - uParams.w + 6. * uStereo.x);
    vec2 rotatedUV = rotate(uv, angle) + .5;
    float edge = .48 * smoothstep(.09, .66, length(uv));
    uv += .5;
    uv.y = clamp(1. - uv.y, .0001, 1.);
    float cycleWidth = 2. * uParams.y;
    float diag = rotatedUV.x - rotatedUV.y;
    vec2 gradUV = uv - .5;
    float dist = length(gradUV + vec2(0., .2 * diag));
    float direction = rotate(gradUV, (.25 - .2 * diag) * PI).x;
    float bump = (1. - pow(1.8 * dist, 1.2)) * pow(uv.y, .3);
    float noise = snoise(uv * 1.35 - t);
    noise += .24 * snoise(uv * 2.85 + .43 * t + noise * .32);
    edge += (1. - edge) * (uParams.z + .076 * uAudio.y) * noise;
    float sm = smoothstep(0., 1., edge);
    direction += diag - 2. * noise * diag * sm * (1. - sm);
    direction += (.14 + .045 * uAudio.x) * sin(7. * uv.y + 1.5 * noise + t);
    bump *= clamp(pow(uv.y, .1), .3, 1.);
    direction *= (.1 + (1.1 - edge) * bump);
    direction *= 1. - .6 * smoothstep(.5, 1., edge);
    direction += .18 * smoothstep(.1, .2, uv.y) * (1. - smoothstep(.2, .4, uv.y));
    direction *= .5 + .5 * uv.y * uv.y;
    if (uParams.x > 1.5) {
        direction = rotatedUV.y + .16 * sin(uv.x * 8. + t * 3.) + .085 * sin(uv.y * 7. - t)
            + direction * .3 + noise * (.055 + uAudio.x * .045);
    }
    direction = direction * cycleWidth - t + .095 * uBeat + .21 * noise;
    float dispersion = clamp(1. - bump, 0., 1.);
    float red = dispersion + .03 * bump * noise - diag;
    float blue = dispersion * 1.3 - .2 * edge;
    float spread = (uParams.x == 1. ? .018 : .004) + .008 * uAudio.z;
    vec3 widths = vec3(.11 * (1. - .4 * bump), .08 * (1. + .4 * bump), .8);
    vec3 stripes = fract(direction + spread * vec3(red, 0., -blue));
    float blur = .023 + min(.10, fwidth(direction));
    vec3 chrome = getColorChanges(stripes, widths, bump, blur);
    float light = dot(chrome, vec3(.22, .61, .17));
    vec3 color = palette(light * light);
    if (uParams.x == 1.) {
        float shift = .5 + .5 * sin(direction * 2.2 + 5. * noise + 2. * uv.x + t);
        vec3 film = palette(.34 + .66 * shift);
        color = mix(uColorA, film, light * light) + .25 * chrome * chrome;
    }
    color += .3 * (chrome - light);
    fragColor = vec4(color, 1.);
}
