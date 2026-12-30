#version 300 es
uniform vec4 uFlakes[95];
uniform float uWidth;
out vec3 flake;

void main() {
    vec4 p = uFlakes[gl_VertexID];
    gl_Position = vec4(2. * p.x - 1., 1. - 2. * p.y, 0., 1.);
    float r = p.z * uWidth;
    gl_PointSize = ceil(2. * abs(r) * (r < 0. ? 1.8 : 1.) + 2.);
    flake = vec3(r, p.w, gl_PointSize);
}
