#version 300 es
precision highp float;
uniform vec3 uColor;
uniform highp int uStyle;
uniform sampler2D uSnow;
in vec2 uv;
flat in vec3 sprite;
flat in highp int starRows;
flat in highp vec4 crystal;
out vec4 outColor;

void main() {
    vec2 delta = (uv - .5) * sprite.z;
    float r = max(.01, abs(sprite.x));
    vec2 q = delta / r;
    vec2 p = abs(q);
    float d = length(p);
    float alpha;
    if (uStyle == 0) { // Snow
        if (sprite.x < 0.) {
            vec2 local = mat2(crystal.x, -crystal.y, crystal.y, crystal.x) * q;
            // Radius 56 in a 128px cell. Reject corners outside the rotated disc.
            vec2 atlas = (crystal.zw + .5 + local * .4375) * vec2(.25, .5);
            float mask = texture(uSnow, atlas).a;
            alpha = mask * 1.35 * (1. - smoothstep(.98, 1.11, d));
        } else {
            alpha = (1. - smoothstep(-.7, .7, (d - .84) * r)) *
                (1. - .44 * smoothstep(.15, 1., d));
        }
    } else if (uStyle == 1) { // Starlight
        float ray = sqrt(p.x) + sqrt(p.y);
        float flare = 1. - smoothstep(.91, 1.03, ray);
        alpha = max(flare, .42 * exp(-6.5 * d * d));
    } else if (uStyle == 2) {
        ivec2 cell = abs(ivec2(floor(uv * 9.)) - ivec2(4));
        int span = (starRows >> (cell.y * 3)) & 7;
        alpha = cell.x < span ? 1. : 0.;
    } else if (uStyle == 3) { // Fireflies
        alpha = .78 * (1. - smoothstep(.10, .24, d)) + .44 * exp(-4.7 * d * d);
    } else if (uStyle == 4) { // Bubbles
        float rim = 1. - smoothstep(.018, .125, abs(d - .87));
        float highlight = 1. - smoothstep(.04, .20, length(q + vec2(.37, .44)));
        alpha = max(highlight, rim * (.57 - .24 * q.y)) + .055 * (1. - smoothstep(.84, .97, d));
    } else { // Comets
        vec2 axis = vec2(.6, .8);
        float along = dot(q, axis);
        float across = abs(dot(q, vec2(axis.y, -axis.x)));
        float head = length(q - .65 * axis);
        float tail = smoothstep(-.92, .68, along) * (1. - smoothstep(.0, .13, across));
        alpha = max(1. - smoothstep(.045, .15, head), tail * (1. - step(.65, along)));
        alpha += .34 * exp(-13. * head * head);
    }
    outColor = vec4(uColor, clamp(alpha, 0., 1.) * sprite.y);
}
