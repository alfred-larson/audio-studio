#version 300 es
uniform vec4 uSprites[95];
uniform float uWidth;
uniform highp int uStyle;
out vec3 sprite;

void main() {
    vec4 p = uSprites[gl_VertexID];
    gl_Position = vec4(2. * p.x - 1., 1. - 2. * p.y, 0., 1.);
    float r = p.z * uWidth;
    float margin = (uStyle == 0 && r < 0.) ? 1.8 : 1.;
    gl_PointSize = ceil(2. * abs(r) * margin + 2.);
    sprite = vec3(r, p.w, gl_PointSize);
}
