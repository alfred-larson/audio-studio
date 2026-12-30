// Paper Shaders Waves (Apache-2.0), adapted from the static pattern:
// animated phase, iridescent four-stop gradient and audio-controlled ridges.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / max(iResolution.x, iResolution.y);
    vec2 p = rotate(uv, .48 + .16 * sin(iTime * .21)) * 10.;
    p.x += iTime + uStereo.x * .7;
    float f = p.x * uParams.y;
    float wave = .5 * cos(f * TWO_PI);
    float zigzag = 2. * abs(fract(f) - .5);
    float irregular = sin(.25 * f * TWO_PI) * cos(f * TWO_PI);
    float irregular2 = .75 * (sin(f * TWO_PI) + .5 * cos(f * PI + iTime));
    float offset = mix(zigzag, wave, smoothstep(0., 1., uParams.x));
    offset = mix(offset, irregular, smoothstep(1., 2., uParams.x));
    offset = mix(offset, irregular2, smoothstep(2., 3., uParams.x));
    offset *= (1.4 + .47 * sin(p.y * .64 - iTime)) * uParams.z * (1. + .25 * uAudio.x);
    float phase = (p.y + offset + .68 * sin(.84 * p.y + iTime + f)) * PI / uParams.w - iTime + .48 * uBeat;
    float shape = .5 + .5 * sin(phase);
    float hue = .5 + .5 * cos(uv.y * 7. + uv.x * 5. + iTime + .47 * uAudio.y + offset);
    vec3 film = palette(.32 + .68 * hue);
    float edge = abs(fract(phase / TWO_PI + .25) - .5);
    float aa = .001 + fwidth(phase) / TWO_PI;
    float ridge = 1. - smoothstep(.001, .011 + aa, edge);
    float strands = .5 + .5 * cos(phase * 9. - p.x * .8);
    float sheen = pow(shape, 4.) * (.68 + .16 * strands);
    vec3 color = film * (.07 + sheen) + exp(-12. * edge) * palette(.85 - .44 * hue) * .52;
    color += ridge * (.32 + .26 * uAudio.z);
    fragColor = vec4(color + uColorA * .6, 1.);
}
