// Paper Shaders Warp (Apache-2.0). Full-screen checks path, four colors,
// shared corner samples and bounded iterations for mobile GPUs.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / max(iResolution.x, iResolution.y) * 4.2;
    float t = uDrift.y;
    float angle = smoothField(uv + uDrift.x).r * TWO_PI;
    float n2 = smoothField(uv * 2. - uDrift.x).r;
    uv += 4. * (uParams.x + .046 * uAudio.x) * n2 * vec2(cos(angle), sin(angle));
    float swirl = uParams.y + .055 * uAudio.y;
    for (int i = 1; i < 7; ++i) {
        float fi = float(i);
        uv.x += swirl / fi * cos(t + fi * 1.5 * uv.y);
        uv.y += swirl / fi * cos(t + fi * uv.x);
    }
    vec2 checks = uv * (.5 + 3.5 * uParams.z);
    float shape = .5 + .5 * sin(checks.x) * cos(checks.y);
    float mixer = 3. * shape;
    float m = fract(mixer);
    float softness = max(.001, .5 * uParams.w + fwidth(mixer));
    float stepValue = smoothstep(max(0., .5 - softness), min(1., .5 + softness), m);
    vec3 color = palette((floor(mixer) + mix(stepValue, m, uParams.w)) / 3.);
    color *= .63 + .44 * abs(sin(uv.x * 2. + uv.y + t));
    fragColor = vec4(color, 1.);
}
