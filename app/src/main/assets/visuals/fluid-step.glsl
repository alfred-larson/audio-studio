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
uniform vec4 uDrive; // bass, attack, stereo pan, midrange
uniform vec2 uEnergy; // RMS, stereo width
out vec4 outColor;

// Large folds feed the transported surface as the previous folds disperse.
vec2 source(vec2 uv) {
    vec2 p = (uv - .5) * vec2(uTexel.y / uTexel.x, 1.);
    float a = 9. * p.y + .47 * uTime + .95 * sin(7. * p.x - .32 * uTime);
    float b = 13. * p.x - .39 * uTime + 1.6 * cos(a * .73);
    return vec2(.5 + .21 * cos(a) + .17 * sin(b) + .09 * cos(a + .72 * b),
                .5 + .48 * sin(.63 * b - a));
}

void main() {
    vec2 uv = gl_FragCoord.xy * uTexel;
    vec2 x = vec2(uTexel.x, 0.);
    vec2 y = vec2(0., uTexel.y);
    vec3 C = texture(uField, uv).rgb;
    vec2 left = uv - x;
    vec2 right = uv + x;
    vec2 bottom = uv - y;
    vec2 top = uv + y;

    if (uPass == 0) {
        vec2 aspect = vec2(uTexel.y / uTexel.x, 1.);
        vec2 a = (uv - vec2(.5 + .27 * sin(.62 * uTime) + .13 * uDrive.z,
                             .58 + .23 * cos(.42 * uTime))) * aspect;
        vec2 b = (uv - vec2(.5 - .28 * cos(.51 * uTime) - .08 * uDrive.z,
                             .32 + .19 * sin(.48 * uTime))) * aspect;
        vec2 velocity = texture(uField, uv - uDt * C.xy * uTexel).xy;
        float bass = .52 * uDrive.x + uDrive.y;
        vec2 stir = exp(-dot(a, a) * 30.) * ((245. + 690. * bass) * vec2(-a.y, a.x)
                  + (13. + 89. * uDrive.y) * vec2(cos(.77 * uTime), sin(.56 * uTime)));
        stir += exp(-dot(b, b) * 29.) * (204. + 310. * uDrive.w + 310. * uEnergy.y) * vec2(b.y, -b.x);
        vec2 walls = smoothstep(vec2(0.), uTexel * 4., min(uv, 1. - uv));
        outColor = vec4(clamp((velocity + stir * uDt) / (1. + 1.15 * uDt), -96., 96.) * walls, 0., 1.);
        return;
    }

    if (uPass == 6) {
        vec2 pos = uv - uDt * (1. + .6 * uEnergy.x + 1.35 * uDrive.y) * texture(uAux, uv).xy * uTexel;
        vec2 material = texture(uField, pos).rg;
        vec2 l = texture(uField, pos - 1.8 * x).rg;
        vec2 r = texture(uField, pos + 1.8 * x).rg;
        vec2 b = texture(uField, pos - 1.8 * y).rg;
        vec2 t = texture(uField, pos + 1.8 * y).rg;
        // Viscous diffusion suppresses sub-cell ridges before normal reconstruction.
        material = mix(material, .25 * (l + r + b + t), 8. * uDt);
        material = mix(material, source(uv), .52 * uDt);
        outColor = vec4(material, l.x - r.x, b.x - t.x);
        return;
    }

    if (uPass == 7) {
        outColor = vec4(source(uv), 0., 0.);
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
        vec2 force = gradient / (length(gradient) + .02) * C.x * 1.2;
        result = texture(uAux, uv).xy + uDt * force * vec2(1., -1.);
    } else if (uPass == 3) {
        float l = left.x < 0. ? -C.x : L.x;
        float r = right.x > 1. ? -C.x : R.x;
        float t = top.y > 1. ? -C.y : T.y;
        float b = bottom.y < 0. ? -C.y : B.y;
        result.x = .5 * (r - l + t - b);
    } else if (uPass == 4) {
        float p = (L.x + R.x + B.x + T.x - texture(uAux, uv).x) * .25;
        result.x = .97 * mix(C.x, p, .82);
    } else {
        result = texture(uAux, uv).xy - .5 * vec2(R.x - L.x, T.x - B.x);
    }
    outColor = vec4(result, 0., 1.);
}
