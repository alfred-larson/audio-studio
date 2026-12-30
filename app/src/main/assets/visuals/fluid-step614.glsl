#version 300 es
precision highp float;
precision highp sampler2D;
// WebGL Fluid Simulation, Copyright (c) 2017 Pavel Dobryakov (MIT).
// Advection, curl, vorticity, divergence, Jacobi pressure, projection and splats;
// adapted to GLES 3 render targets and post-DSP audio instead of pointer input.
uniform sampler2D uField;
uniform sampler2D uAux;
uniform vec2 uTexel;
uniform int uPass;
uniform float uTime;
uniform float uDt;
uniform vec4 uDrive; // bass, attack, stereo pan, treble
out vec4 outColor;

void main() {
    vec2 uv = gl_FragCoord.xy * uTexel;
    vec2 x = vec2(uTexel.x, 0.);
    vec2 y = vec2(0., uTexel.y);
    vec3 C = texture(uField, uv).rgb;
    vec2 left = uv - x;
    vec2 right = uv + x;
    vec2 bottom = uv - y;
    vec2 top = uv + y;

    if (uPass == 0 || uPass == 6) {
        vec2 head = vec2(.50 + .31 * sin(.62 * uTime) + .09 * uDrive.z,
                         .51 + .37 * sin(.29 * uTime + .78));
        vec2 tail = vec2(.48 - .34 * cos(.51 * uTime + .7), .48 - .36 * sin(.34 * uTime));
        float aspect = uTexel.y / uTexel.x;
        vec2 a = (uv - head) * vec2(aspect, 1.);
        vec2 b = (uv - tail) * vec2(aspect, 1.);
        float ga = exp(-dot(a, a) * 112.);
        float gb = exp(-dot(b, b) * 77.);
        if (uPass == 0) {
            vec2 velocity = texture(uField, uv - uDt * C.xy * uTexel).xy / (1. + .43 * uDt);
            vec2 stir = ga * ((620. + 850. * uDrive.x + 1850. * uDrive.y) * vec2(-a.y, a.x)
                       + (46. + 132. * uDrive.y) * vec2(cos(.77 * uTime), sin(.56 * uTime)));
            stir += gb * 675. * vec2(b.y, -b.x);
            vec2 walls = smoothstep(vec2(0.), uTexel * 2., min(uv, 1. - uv));
            outColor = vec4(clamp(velocity + stir * uDt, -160., 160.) * walls, 0., 1.);
        } else {
            vec2 v = texture(uAux, uv).xy;
            vec3 material = texture(uField, uv - uDt * v * uTexel).rgb;
            material = material / (1. + .115 * uDt);
            vec3 ink = ga * (vec3(.39, .24, .036) + vec3(.32, .03, .14) * uDrive.y)
                     + gb * vec3(.32, .055, .38);
            outColor = vec4(min(vec3(1.3), material + uDt * ink), 1.);
        }
        return;
    }

    if (uPass == 7) {
        vec2 p = uv - .5;
        float fold = p.x + .14 * sin(10. * p.y) + .09 * cos(13. * p.y + 4. * p.x);
        float band = .5 + .5 * sin(17. * fold + 5. * p.y + .7 * cos(13. * p.x));
        float pool = .5 + .5 * cos(4.5 * p.y - 7. * p.x);
        outColor = vec4(.12 + .49 * band, .10 + .5 * band * pool, .12 + .44 * band * (1. - pool), 1.);
        return;
    }

    vec2 L = texture(uField, left).xy;
    vec2 R = texture(uField, right).xy;
    vec2 B = texture(uField, bottom).xy;
    vec2 T = texture(uField, top).xy;
    vec2 result = vec2(0.);
    if (uPass == 1) {
        result.x = .5 * (R.y - L.y - T.x + B.x);
    } else if (uPass == 2) {
        vec2 gradient = .5 * vec2(abs(T.x) - abs(B.x), abs(R.x) - abs(L.x));
        vec2 force = gradient / (length(gradient) + .0001) * texture(uField, uv).x * 25.;
        result = clamp(texture(uAux, uv).xy + uDt * force * vec2(1., -1.), -160., 160.);
    } else if (uPass == 3) {
        float l = left.x < 0. ? -C.x : L.x;
        float r = right.x > 1. ? -C.x : R.x;
        float t = top.y > 1. ? -C.y : T.y;
        float b = bottom.y < 0. ? -C.y : B.y;
        result.x = .5 * (r - l + t - b);
    } else if (uPass == 4) {
        result.x = (L.x + R.x + B.x + T.x - texture(uAux, uv).x) * .25;
    } else {
        result = texture(uAux, uv).xy - vec2(R.x - L.x, T.x - B.x);
    }
    outColor = vec4(result, 0., 1.);
}
