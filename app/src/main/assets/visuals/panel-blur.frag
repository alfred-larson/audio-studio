#version 300 es
precision highp float;
uniform sampler2D uScene;
uniform vec2 uPixel;
uniform vec2 uStep;
uniform bool uReduce;
out vec4 outColor;

void main() {
    vec2 uv = gl_FragCoord.xy * uPixel;
    vec2 a = uStep;
    vec2 b = vec2(a.x, -a.y);
    // Four bilinear taps in the reduction pass, then a soft tent in
    // the reduced buffer. No full-size blur or mip chain is required.
    vec4 corners = texture(uScene, uv - a) + texture(uScene, uv + a)
                 + texture(uScene, uv - b) + texture(uScene, uv + b);
    if (uReduce) {
        outColor = corners * .25;
        return;
    }
    vec2 x = vec2(a.x, 0.);
    vec2 y = vec2(0., a.y);
    vec4 sides = texture(uScene, uv - x) + texture(uScene, uv + x)
               + texture(uScene, uv - y) + texture(uScene, uv + y);
    outColor = (corners + 2. * sides + 4. * texture(uScene, uv)) * .0625;
}
