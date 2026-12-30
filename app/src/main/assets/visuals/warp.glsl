// Paper Shaders Warp (Apache-2.0). Full-screen checks path, four colors,
// shared corner samples and bounded iterations for mobile GPUs.
uniform float uNight;
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / max(iResolution.x, iResolution.y) * 3.1;
    float t = uDrift.y;
    float angle = smoothField(uv + uDrift.x).r * TWO_PI;
    float n2 = smoothField(uv * 2. - uDrift.x).r;
    uv += 4. * (uParams.x + .046 * uAudio.x) * n2 * vec2(cos(angle), sin(angle));
    float swirl = uParams.y + .055 * uAudio.y;
    for (int i = 1; i < 5; ++i) {
        float fi = float(i);
        uv.x += swirl / fi * cos(t + fi * 1.5 * uv.y);
        uv.y += swirl / fi * cos(t + fi * uv.x);
    }
    vec2 checks = uv * (.5 + 3.5 * uParams.z);
    float shape = .5 + .5 * sin(checks.x) * cos(checks.y);
    float mixer = 3. * shape;
    if (uParams.w > 1.) {
        float band = abs(fract(mixer + .08 * uBeat) - .5);
        // Integrate each luminous line over a pixel. At reduced resolution
        // narrow highlights otherwise dissolve into a trail of bright dots.
        float aa = min(.18, .5 * fwidth(mixer));
        float a = 1. / 94. + aa;
        float b = 1. / 112. + aa;
        float line = exp(-band / a) / (94. * a)
                   + .65 * exp(-abs(band - .052) / b) / (112. * b);
        vec3 film = palette(.5 + .42 * sin(uv.x + .6 * uv.y + t));
        vec3 glow = vec3(.32 * exp(-band * 8.) + line * (1.15 + .22 * uAudio.z));
        vec3 iris = film * vec3(.48, .33, .71) + vec3(.018, .008, .035);
        film = mix(film + glow, iris + glow * vec3(.54, .42, .76), uNight);
        fragColor = vec4(film, 1.);
        return;
    }
    float m = fract(mixer);
    float softness = max(.001, .5 * uParams.w + fwidth(mixer));
    float stepValue = smoothstep(max(0., .5 - softness), min(1., .5 + softness), m);
    vec3 color = palette((floor(mixer) + mix(stepValue, m, uParams.w)) / 3.);
    color *= .35 + .67 * abs(sin(uv.x * 2. + uv.y + t + .35 * uBeat));
    color += (.09 + .12 * uAudio.z) * pow(abs(cos(mixer * PI)), 22.);
    fragColor = vec4(color, 1.);
}
