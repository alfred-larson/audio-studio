// Shabon FX WaterCaustics (MIT, Wrennly), two animated Voronoi layers.
float cells(vec2 p, float t) {
    vec2 cell = floor(p);
    vec2 local = fract(p);
    // A site outside this 3x3 window is at least 1.12 cells away.
    float first = 1.12 * 1.12;
    float second = first;
    for (int x = -1; x <= 1; ++x) {
        for (int y = -1; y <= 1; ++y) {
            vec2 offset = vec2(float(x), float(y));
            vec2 seed = nodeAt(ivec2(cell) + ivec2(x, y)).ba;
            vec2 delta = offset - local + .5 + .38 * sin(seed * TWO_PI + t * (1. + seed.yx));
            float d = dot(delta, delta);
            second = min(second, max(d, first));
            first = min(first, d);
        }
    }
    return sqrt(second) - sqrt(first);
}
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    float t = iTime * .57;
    vec2 p = rotate(uv, uParams.w + .14 * sin(t));
    p += .14 * vec2(sin(p.y * 2.5 + t), cos(p.x * 2.6 - t));
    float a = cells(p * uParams.x, t);
    float b = cells(rotate(p, .63) * uParams.x * 1.46 + 2.3, t * 1.17);
    vec3 depth = mix(uColorD, uColorB, exp(-dot(uv, uv) * 1.3) * .44);
    vec3 light = uColorA * (.24 * exp(-a * 11.) + .42 * exp(-a * 46.));
    light += uColorC * (.18 * exp(-b * 9.) + .18 * exp(-b * 36.));
    fragColor = vec4(depth + light * (uParams.y + .24 * uBeat + .19 * uAudio.z), 1.);
}
