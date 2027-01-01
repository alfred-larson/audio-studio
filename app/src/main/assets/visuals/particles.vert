#version 300 es
uniform vec4 uSprites[95];
uniform vec2 uSize;
uniform highp int uStyle;
out vec2 uv;
flat out vec3 sprite;
flat out highp int starRows;
flat out highp vec4 crystal;

void main() {
    vec4 p = uSprites[gl_InstanceID];
    float r = p.z * uSize.x;
    float side = ceil(2. * abs(r) + 2.);
    starRows = 0;
    crystal = vec4(0.);
    if (uStyle == 0 && r < 0.) {
        float kind = mod(floor(p.w), 8.);
        float angle = floor(p.w / 8.) * (6.28318530718 / 2048.);
        crystal = vec4(cos(angle), sin(angle), mod(kind, 4.), floor(kind * .25));
        p.w = fract(p.w) * 2.;
    } else if (uStyle == 2) {
        // Row bits are integers and opacity is stored in the fractional part.
        // Set the footprint once from the star's fixed radius, regardless of frame.
        starRows = int(p.w);
        p.w = fract(p.w) * 2.;
        side = 9. * max(1., floor(r / 4.5 + .5));
        p.xy = (floor(p.xy * uSize - .5 * side + .5) + .5 * side) / uSize;
    }
    // Clip only the part outside the viewport. A GL point may disappear
    // completely when its centre crosses an edge during a tilt.
    uv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    vec2 position = p.xy + (uv - .5) * side / uSize;
    gl_Position = vec4(2. * position.x - 1., 1. - 2. * position.y, 0., 1.);
    sprite = vec3(r, p.w, side);
}
