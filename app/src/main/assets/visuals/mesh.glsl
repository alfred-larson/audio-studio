// Paper Shaders Mesh Gradient (Apache-2.0). Removed optional grain passes;
// use DSP-controlled distortion/swirl, up to four opaque stops.
vec2 getPosition(int i, float t) {
    float a = float(i) * .37;
    float b = .6 + fract(float(i) / 3.) * .9;
    float c = .8 + fract(float(i + 1) / 4.);
    return .5 + .5 * vec2(sin(t * b + a), cos(t * c + a * 1.5));
}
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = rotate(fragCoord / iResolution - .5, uParams.w) + .5;
    float t = .5 * (iTime + 41.5);
    float radius = smoothstep(0., 1., length(uv - .5));
    float center = (1. - radius) * (uParams.x + .15 * uAudio.x);
    for (float i = 1.; i <= 2.; i++) {
        float y = smoothstep(0., 1., uv.y);
        uv.x += center / i * sin(t + i * .4 * y) * cos(.2 * t + i * 2.4 * y);
        uv.y += center / i * cos(t + i * 2. * smoothstep(0., 1., uv.x));
    }
    vec2 rotated = rotate(uv - .5, -3. * (uParams.y + .17 * uAudio.y + .25 * uBeat) * radius) + .5;
    vec3 color = vec3(0.);
    float totalWeight = 0.;
    for (int i = 0; i < 4; ++i) {
        if (i >= int(uParams.z)) break;
        vec2 pos = getPosition(i, t);
        float weight = 1. / (pow(length(rotated - pos), 3.5) + .001);
        color += palette(float(i) / 3.) * weight;
        totalWeight += weight;
    }
    float sheen = .5 + .5 * sin(6. * rotated.x + .6 * t - 5. * rotated.y);
    fragColor = vec4(color / max(.0001, totalWeight) * (.43 + .64 * sheen), 1.);
}
