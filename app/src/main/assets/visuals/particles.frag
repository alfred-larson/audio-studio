#version 300 es
precision highp float;
uniform vec3 uColor;
uniform highp int uStyle;
in vec3 sprite;
out vec4 outColor;

void main() {
    vec2 delta = (gl_PointCoord - .5) * sprite.z;
    float r = max(.01, abs(sprite.x));
    vec2 q = delta / r;
    vec2 p = abs(q);
    float d = length(p);
    float alpha;
    if (uStyle == 0) { // Snow
        float edge = d * r - r;
        if (sprite.x < 0.) {
            vec2 arm = abs(delta);
            float ray = min(arm.y, abs(.8660254 * arm.x - .5 * arm.y));
            edge = max(length(delta) - 1.8 * r, ray - .55);
        }
        alpha = 1. - smoothstep(-.5, .5, edge);
    } else if (uStyle == 1) { // Starlight
        float ray = sqrt(p.x) + sqrt(p.y);
        float flare = 1. - smoothstep(.91, 1.03, ray);
        alpha = max(flare, .42 * exp(-6.5 * d * d));
    } else if (uStyle == 2) { // A pixel silhouette with subpixel motion
        float cell = max(.55, r / 9.);
        vec2 pos = abs(delta);
        float core = max(pos.x, pos.y) - 3. * cell;
        float horizontal = max(pos.x - r, pos.y - cell);
        float vertical = max(pos.x - cell, pos.y - r);
        alpha = 1. - smoothstep(-.5, .5, min(core, min(horizontal, vertical)));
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
