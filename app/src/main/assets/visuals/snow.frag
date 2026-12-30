#version 300 es
precision highp float;
uniform vec3 uColor;
in vec3 flake;
out vec4 outColor;

void main() {
    vec2 p = abs(gl_PointCoord - .5) * flake.z;
    float d = length(p) - abs(flake.x);
    if (flake.x < 0.) {
        float arm = min(p.y, abs(.8660254 * p.x - .5 * p.y));
        d = max(length(p) + 1.8 * flake.x, arm - .55);
    }
    outColor = vec4(uColor, flake.y * (1. - smoothstep(-.5, .5, d)));
}
