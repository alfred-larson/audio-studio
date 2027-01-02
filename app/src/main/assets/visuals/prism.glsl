#define FLOW_SURFACE
uniform vec4 uFlow;

// A single, continuous sheet of iridescent film. Frequencies are multiples of
// 0.1 so the render thread can reduce the clock modulo 20 pi without a jump.
void mainImage(out vec4 fragColor, vec2 fragCoord) {
    float t = iTime + uParams.w;
    vec2 p = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    p *= 4.46 * uParams.x;
    p += vec2(.35, .12) + .32 * vec2(sin(.4 * t), cos(.3 * t));
    vec2 q = p + .61 * sin(p.yx * 1.15 + vec2(.3, -.2) * t + vec2(1.7, .4));
    q += .33 * sin(vec2(q.x + 1.3 * q.y, 1.2 * q.x - q.y) + vec2(-.6, .3) * t);
    // Bass runs diagonally through the film. The reflected spectrum travels
    // across the folds at a separate rate driven by the upper bands.
    vec2 sweep = sin(vec2(.73 * q.x + 1.02 * q.y - .5 * t - uFlow.x,
                          .96 * q.x - .67 * q.y + .4 * t + uFlow.y));
    q += uFlow.z * vec2(.20 * sweep.x, -.15 * sweep.y);
    q += .117 * sin(3.18 * q.yx + vec2(.6, .8) * t);
    q += .043 * sin(6.5 * q + vec2(.5, -.8) * t);

    // Bend the broad faces around two intersecting, rounded creases.
    vec2 d = sin(vec2(.96 * q.y - .58 * q.x, .88 * q.x + .82 * q.y)
                 + vec2(.2, -.3) * t + vec2(.83, .07));
    d += .42 * sin(q.yx * vec2(1.8, 1.36) + vec2(-.3, .4) * t);
    float twist = .5 * sin(q.x * 1.47 - .6 * q.y + .4 * t) + .5 * cos(q.y * 1.02 + .3 * t);
    vec2 softness = vec2(.058, .092) + .051 * vec2(twist, -twist);
    vec2 tilt = d * inversesqrt(d * d + softness * uParams.y);
    vec2 m = q + .48 * tilt - .29 * tilt.yx;
    float face = .57 * sin(1.2 * m.x + .26 * m.y + .4 * t)
               + .42 * cos(1.25 * m.y - .22 * m.x - .2 * t) + .25 * tilt.y;
    face += .26 * uFlow.w * sweep.y;
    vec3 base = mix(uColorA, uColorB, smoothstep(-1.23, -.03, face));
    base = mix(base, uColorC, smoothstep(.11, .86, face));
    float light = .61 * tilt.x + .55 * tilt.y + .61 * sin(m.x - .95 * m.y + .3 * t);
    light += .34 * uFlow.w * sweep.y;
    vec3 gold = vec3(1.14, 1.04, .35);
    vec3 iris = mix(uColorD, gold, smoothstep(-.42, .23, light + .31 * twist));
    base = mix(base, iris, .91 * (1. - smoothstep(.08, .74, abs(light - .15)))
                           * smoothstep(-.68, .25, twist + .25 * face));
    vec3 bounce = mix(vec3(.78, .5, 1.1), uColorD, smoothstep(-1.35, -.52, light));
    base = mix(base, bounce, smoothstep(.58, 1.23, -face) * smoothstep(.14, .88, -light));

    // The folds reflect narrower bands than the open faces. Soften just the
    // subpixel highlights as the film moves past the viewer.
    float rim = 1. - tilt.x * tilt.x * tilt.y * tilt.y;
    float phase = (3.4 + 2.3 * twist) * (tilt.x + .79 * tilt.y)
                + 1.9 * twist + 1.84 * sin(1.57 * m.x + 1.6 * m.y - .3 * t);
    phase += 1.38 * uFlow.w * sweep.y;
    float detail = 1. - smoothstep(.23, .96, fwidth(phase));
    float band = phase + .43 * detail * sin(3.7 * phase - 2.3 * twist);
    vec3 edge = mix(uColorB, uColorD, smoothstep(-.02, .94, sin(band)));
    edge = mix(edge, gold, smoothstep(0., .98, cos(band)));
    edge = mix(edge, uColorA * .72, smoothstep(.28, .86, -sin(phase)) * smoothstep(.18, .88, -cos(phase)));
    float reflectance = .64 + .29 * sin(q.x - .72 * q.y - .4 * t);
    base = mix(base, edge, smoothstep(.15, .91, rim) * reflectance);
    float glint = smoothstep(.6, 1., sin(phase * 2.83 + twist * 4. + light));
    base += (.36 * glint * detail + .034) * rim * rim * uParams.z;
    fragColor = vec4(base * 1.32, 1.);
}
