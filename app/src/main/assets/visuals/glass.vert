#version 300 es
// The base scene is drawn once. The remaining instances are tightly clipped
// cards and controls. A tilted control shares its parent card's projection.
uniform vec4 uLayout;
uniform vec2 iResolution;
uniform vec4 uPanels[40];
uniform vec4 uClip[40];
uniform vec2 uProfile[40]; // radius, lift (-1 for panels)
uniform vec3 uAnchor[40];  // parent centre, perspective scale
uniform vec3 uLean;
uniform vec3 uRotation;
out vec2 local;
flat out vec4 clipRect;
flat out vec4 pane;
flat out vec2 profile;

void main() {
    vec2 uv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    if (gl_InstanceID == 0) {
        pane = vec4(0.);
        local = vec2(0.);
        clipRect = vec4(0.);
        profile = vec2(0.);
        gl_Position = vec4(uv * 2. - 1., 0., 1.);
        return;
    }
    int index = int(uLayout.w) - gl_InstanceID;
    pane = uPanels[index];
    clipRect = uClip[index];
    profile = uProfile[index];
    vec3 anchor = uAnchor[index];
    bool card = 2. * pane.z < uLayout.x - .1;
    vec2 pad = card ? 1.25 * uLayout.xy / iResolution : vec2(0.);
    vec2 extent = pane.zw + pad;
    local = mix(-extent, extent, uv);
    vec2 center = anchor.z > 0. ? anchor.xy : pane.xy;
    vec2 offset = local + (pane.xy - center);
    float w = 1.;
    if (anchor.z > 0. || (card && profile.x < 0.)) {
        float scale = anchor.z > 0. ? anchor.z : max(1., max(pane.z, pane.w) / 190.);
        w += dot(offset, uLean.yz) / (scale * scale);
        offset = vec2(uRotation.x * offset.x, dot(uRotation.yz, offset));
        center.x += uLean.x;
    }
    vec2 pos = (center * w + offset) / uLayout.xy;
    gl_Position = vec4(pos * vec2(2., -2.) + vec2(-w, w), 0., w);
}
