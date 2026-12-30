#version 300 es
precision highp float;
precision highp int;
uniform vec2 iResolution;
uniform float iTime;
uniform vec3 uColorA, uColorB, uColorC, uColorD;
uniform vec4 uParams;
uniform vec4 uAudio; // bass, midrange, treble, loudness
uniform vec2 uStereo; // -1 left, +1 right; side energy
uniform float uBeat;
uniform vec3 uTints[3]; // gradient start, accent, gradient end
uniform vec3 uGrade; // theme link, cos(hue), sin(hue)
out vec4 outColor;
const float PI = 3.14159265359;
const float TWO_PI = 6.28318530718;
vec2 rotate(vec2 uv, float th) {
    return mat2(cos(th), sin(th), -sin(th), cos(th)) * uv;
}
vec3 palette(float value) {
    float t = clamp(value, 0., 1.) * 3.;
    vec3 col = mix(uColorA, uColorB, min(t, 1.));
    col = mix(col, uColorC, clamp(t - 1., 0., 1.));
    return mix(col, uColorD, max(0., t - 2.));
}

// Each integer node has one immutable value. Fetch the four neighbours
// independently so interpolation also crosses the last column continuously.
uniform highp sampler2D uNodes;
uniform vec4 uDrift;
vec4 nodeAt(ivec2 cell) {
    ivec2 size = textureSize(uNodes, 0);
    return texelFetch(uNodes, (cell + size / 2) & (size - 1), 0);
}
vec3 smoothField(vec2 p) {
    ivec2 cell = ivec2(floor(p));
    vec2 f = p - vec2(cell);
    vec2 blend = f * f * (3. - 2. * f);
    vec3 a = mix(nodeAt(cell).rgb, nodeAt(cell + ivec2(1,0)).rgb, blend.x);
    vec3 b = mix(nodeAt(cell + ivec2(0,1)).rgb, nodeAt(cell + ivec2(1,1)).rgb, blend.x);
    return mix(a, b, blend.y);
}
