#version 300 es
// Instance zero is the untouched scene. Each following strip covers only a
// visible rectangle. The first entry in the layout wins where panes overlap.
uniform vec4 uLayout;
uniform vec4 uPanels[16];
uniform vec2 uClip[16];
uniform vec4 uLean;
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
    local = (uv * 2. - 1.) * pane.zw;
    vec2 center = pane.xy;
    vec2 offset = local;
    float w = 1.;
    if (2. * pane.z < uLayout.x - .1) {
        float extent = max(1., max(pane.z, pane.w) / 190.);
        offset = vec2(uRotation.x * local.x, dot(uRotation.yz, local));
        w += dot(local, uLean.zw) / (extent * extent);
        center += uLean.xy;
    }
    // Perspective-correct interpolation supplies each fragment's local
    // coordinate without inverting a homography at every screen pixel.
    vec2 pos = (center * w + offset) / uLayout.xy;
    gl_Position = vec4(pos * vec2(2., -2.) + vec2(-w, w), 0., w);
}
