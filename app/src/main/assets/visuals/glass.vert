#version 300 es
// Instance zero is the untouched scene. Each following strip covers only a
// visible rectangle. The first entry in the layout wins where panes overlap.
uniform vec4 uLayout;
uniform vec2 iResolution;
uniform vec4 uPanels[16];
uniform vec2 uClip[16];
uniform vec3 uLean;
uniform vec3 uRotation;
out vec2 local;
flat out vec2 clipY;
flat out vec4 pane;

void main() {
    vec2 uv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    if (gl_InstanceID == 0) {
        pane = vec4(0.);
        local = vec2(0.);
        clipY = vec2(0.);
        gl_Position = vec4(uv * 2. - 1., 0., 1.);
        return;
    }
    int index = int(uLayout.w) - gl_InstanceID;
    pane = uPanels[index];
    clipY = uClip[index];
    // Cover both sides of the physical edge. The fragment shader blends
    // the last pixel based on the original (unpadded) rounded rectangle.
    bool card = 2. * pane.z < uLayout.x - .1;
    vec2 pad = card ? 1.25 * uLayout.xy / iResolution : vec2(0.);
    local = (uv * 2. - 1.) * (pane.zw + pad);
    vec2 center = pane.xy;
    vec2 offset = local;
    float w = 1.;
    if (card) {
        float extent = max(1., max(pane.z, pane.w) / 190.);
        offset = vec2(uRotation.x * local.x, dot(uRotation.yz, local));
        w += dot(local, uLean.yz) / (extent * extent);
        center.x += uLean.x;
    }
    // Perspective-correct interpolation supplies each fragment's local
    // coordinate without inverting a homography at every screen pixel.
    vec2 pos = (center * w + offset) / uLayout.xy;
    gl_Position = vec4(pos * vec2(2., -2.) + vec2(-w, w), 0., w);
}
