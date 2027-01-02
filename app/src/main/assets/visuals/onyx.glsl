#define FLOW_SURFACE
uniform vec4 uFlow;
uniform float uNight;

// Analytic reflection of a narrow light. Accounting for the pixel footprint
// keeps an oblique streak from breaking into dots when the metal moves.
float beam(float offset, float width) {
    float footprint = fwidth(offset);
    float span = sqrt(width * width + .28 * footprint * footprint);
    return span * width / (span * span + offset * offset);
}

// The calm surface and the ripples use the same continuously warped domain.
// Time is periodic over 20 pi, including the shifts in the finer ripples.
vec3 onyxNormal(vec2 p, float t, out float rim, out float sheen) {
    vec2 q = p + .31 * sin(vec2(1.31 * p.y + .36 * p.x, 1.54 * p.x - .29 * p.y) + vec2(-.3, .4) * t);
    q += .25 * sin(1.9 * q.yx + vec2(.4, .3) * t + vec2(1.7, .24));
    // A swell moves along the boundary between the polished and broken metal.
    // The reflected light crosses it in the opposite direction.
    vec2 sweep = sin(vec2(1.21 * q.x + .65 * q.y - .4 * t - uFlow.x,
                          .89 * q.y - .73 * q.x + .6 * t + uFlow.y));
    q += vec2(.066, .043) * uFlow.zw * sweep.yx;
    float s = mix(q.y, p.y, .62) - .16 * q.x + .105 * sin(q.x * 2.4 + .4 * t);
    s += .29 * uFlow.z * sweep.x;
    float wave = sin(s * 1.02 - .2 * t + .11 * sin(q.x + q.y + .5 * t));
    float inside = 1. - smoothstep(.18, .62, abs(wave));
    vec2 m = q + (.20 + .07 * inside) * sin(2.6 * q.yx + vec2(.6, -.5) * t);
    m += .115 * sin(m.yx * 4.61 + vec2(-.7, .3) * t);
    vec2 d = sin(vec2(m.x * 1.4 + 1.15 * m.y, m.y * 1.4 - .66 * m.x) + vec2(.4, -.2) * t);
    vec2 slope = d * inversesqrt(d * d + .10);
    m += .04 * sin(8.24 * m.yx + .6 * t);
    m += .029 * sin(vec2(11. * m.x + 8. * m.y, 13.1 * m.y - 9. * m.x) + .7 * t);
    vec2 inner = .36 * vec2(sin(6.8 * m.x + .3 * t), sin(7. * m.y - .41 * m.x + .4 * t))
               + .46 * slope + .19 * sin(m.yx * 13.8 - .3 * t) + .081 * cos(m * 21.1 + .4 * t);
    rim = abs(wave) - .60 + .13 * sin(2.84 * q.x + .4 * t);
    float f = rim * inversesqrt(.006 + rim * rim);
    vec2 outer = vec2(.41 * sin(1.8 * q.x + .4 * t), .23 * sin(2.07 * q.y - .3 * t) + .31 * wave);
    outer += .17 * sin(3.1 * q + vec2(-.5, .3) * t);
    vec2 field = mix(inner, outer, .5 + .5 * f);
    field += (1. - f * f) * vec2(.165, .53) * wave * 1.55;
    field += (.109 - .079 * f) * sin(5.32 * m.yx + vec2(.5, -.6) * t) * f * f;
    sheen = .78 + .58 * smoothstep(-.38, .88, sin(q.x * 2.37 + q.y - .5 * t));
    sheen *= 1. + .34 * uFlow.w * sweep.y;
    rim = beam(rim, .018) * (.58 + .41 * sin(2.6 * m.x + .3 * t));
    return normalize(vec3(field * uParams.y, .65));
}

void mainImage(out vec4 fragColor, vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    vec2 p = uv * (3.6 * uParams.x) + vec2(.32, .08);
    p.x *= .92;
    float rim, sheen;
    vec3 n = onyxNormal(p, iTime + uParams.w, rim, sheen);
    vec3 r = reflect(normalize(vec3(uv * .35, -1.)), n);
    float fresnel = 1. - n.z;

    // Narrow softboxes trace the folds, while two opposing spots pick out
    // compact highlights in the valleys. Leave the unlit metal almost black.
    float x = .92 * r.x + .31 * r.z;
    float y = r.y + .08 * r.x + .14 * r.z;
    float key = beam(y - .66, .093) * smoothstep(-.09, .45, r.z) * smoothstep(-.93, -.16, r.x);
    float strip = beam(x + .62, .070) * smoothstep(-.36, .17, r.z) * smoothstep(.25, .84, r.y);
    float bounce = beam(y + .86, .06) * smoothstep(.16, .79, r.x + r.z);
    float edge = beam(r.z - .09, .126) * smoothstep(-.47, .71, r.y - r.x);
    float line = beam(r.z + .38, .017) + .34 * beam(r.z - .56, .025);
    float soft = beam(r.y + .43 * r.z - .64, .17) * smoothstep(.03, .93, r.x);
    float pin = beam(r.y - .02, .016) * smoothstep(.54, .89, -r.x);
    float left = beam(dot(r, vec3(-.39, -.15, .91)) - .995, .021);
    float right = beam(dot(r, vec3(.485, -.72, .488)) - .99, .037);
    float spec = 1.1 * pin + .94 * right + 1.24 * key + 1.12 * strip + 1.08 * bounce
               + .60 * edge + .33 * soft + 1.35 * left + .48 * line;
    spec = spec * sheen * uParams.z + .52 * rim + .33 * beam(r.z + .72, .086);
    float reflection = uv.x + .16 * r.x + .06 * r.y + .29 * uFlow.w * (sheen - 1.);
    vec3 dye = mix(uColorC, uColorD, smoothstep(-.40, .47, reflection));
    vec3 color;
    if (uNight > .5) {
        color = uColorA + uColorB * (.49 * smoothstep(.27, .98, y));
        float light = max(0., dot(n, vec3(-.37, .93, .04)));
        color += .165 * dye * light * light * (.43 + .57 * smoothstep(-1., .33, r.z));
        color += dye * (max(0., spec - .083) + .16 * fresnel * fresnel);
        color += vec3(.84, .74, .95) * smoothstep(.95, 1.68, spec);
    } else {
        // Keep the contours in daylight, with a pearl base under the dark labels.
        float shade = smoothstep(-.8, .88, y - .41 * r.x + .28 * fresnel);
        vec3 pearl = mix(vec3(1.16, 1.03, 1.22), dye, .16 + .46 * shade);
        vec3 vein = mix(vec3(.21, .13, .45), dye, .52);
        color = mix(pearl, vein, .90 * smoothstep(.11, .48, spec));
        color = mix(color, vec3(1.28, 1.24, 1.35), smoothstep(.47, 1.12, spec));
    }
    fragColor = vec4(color * 1.32, 1.);
}
