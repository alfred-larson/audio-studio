#version 300 es
// Instance zero is the untouched scene. Each following strip covers only a
// visible rectangle. The first entry in the layout wins where panes overlap.
uniform vec4 uLayout;
uniform vec4 uPanels[16];
uniform vec2 uClip[16];
uniform vec4 uLean;
flat out vec4 pane;

void main() {
    vec2 uv = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    if (gl_InstanceID == 0) {
        pane = vec4(0.);
        gl_Position = vec4(uv * 2. - 1., 0., 1.);
        return;
    }
    int index = int(uLayout.w) - gl_InstanceID;
    pane = uPanels[index];
    vec2 extent = pane.zw;
    if (any(notEqual(uLean.xy, vec2(0.)))) extent += vec2(12.);
    vec2 start = pane.xy - extent;
    vec2 end = pane.xy + extent;
    start.y = max(start.y, uClip[index].x);
    end.y = max(start.y, min(end.y, uClip[index].y));
    vec2 position = mix(start, end, uv) / uLayout.xy;
    gl_Position = vec4(position * vec2(2., -2.) + vec2(-1., 1.), 0., 1.);
}
