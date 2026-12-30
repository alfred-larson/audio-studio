#version 300 es
uniform vec4 uSprites[95];
uniform float uWidth;
uniform highp int uStyle;
out vec3 sprite;
flat out highp int starRows;

void main() {
    vec4 p = uSprites[gl_VertexID];
    gl_Position = vec4(2. * p.x - 1., 1. - 2. * p.y, 0., 1.);
    float r = p.z * uWidth;
    float margin = (uStyle == 0 && r < 0.) ? 1.8 : 1.;
    gl_PointSize = ceil(2. * abs(r) * margin + 2.);
    starRows = 0;
    if (uStyle == 2) {
        // Row bits are integers and opacity is stored in the fractional part.
        // Set the footprint once from the star's fixed radius, regardless of frame.
        starRows = int(p.w);
        p.w = fract(p.w) * 2.;
        gl_PointSize = 9. * max(1., floor(r / 4.5 + .5));
    }
    sprite = vec3(r, p.w, gl_PointSize);
}
