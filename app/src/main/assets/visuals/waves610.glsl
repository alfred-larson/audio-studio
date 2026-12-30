// Paper Shaders Waves (Apache-2.0), adapted from the static pattern:
// animated phase, iridescent four-stop gradient and audio-controlled ridges.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / max(iResolution.x, iResolution.y);
    vec2 p = rotate(uv, .25 + .16 * sin(iTime * .21)) * 14.;
    p.x += iTime + uStereo.x * .7;
    float f = p.x * uParams.y;
    float wave = .5 * cos(f * TWO_PI);
    float zigzag = 2. * abs(fract(f) - .5);
    float irregular = sin(.25 * f * TWO_PI) * cos(f * TWO_PI);
    float irregular2 = .75 * (sin(f * TWO_PI) + .5 * cos(f * PI + iTime));
    float offset = mix(zigzag, wave, smoothstep(0., 1., uParams.x));
    offset = mix(offset, irregular, smoothstep(1., 2., uParams.x));
    offset = mix(offset, irregular2, smoothstep(2., 3., uParams.x));
    offset *= 2. * uParams.z * (1. + .19 * uAudio.x);
    float phase = (p.y + offset + .5 * sin(.55 * p.y + iTime)) * PI / uParams.w - iTime;
    float shape = .5 + .5 * sin(phase);
    float aa = .0001 + fwidth(shape);
    float ridge = smoothstep(.91 - aa, 1. + aa, shape);
    float hue = .5 + .5 * cos(uv.y * 7. + uv.x * 5. + iTime + .47 * uAudio.y);
    vec3 color = palette(.36 + .64 * hue) * (.08 + .69 * shape * shape);
    color += ridge * (.29 + .20 * uAudio.z);
    color += palette(.5 + .5 * cos(phase + uv.x)) * .2 * pow(abs(sin(phase * 2.)), 8.);
    fragColor = vec4(color + uColorA * .55, 1.);
}
