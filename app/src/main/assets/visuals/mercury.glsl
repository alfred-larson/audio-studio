#define FULL_SURFACE_METAL
// Paper Shaders Warp (Apache-2.0) domain distortion and Shabon FX LiquidMetalBlob
// (MIT, Wrennly) reflections, adapted to a continuous height field.
uniform vec2 uRipple; // seconds since bass attack, intensity

vec3 surfaceNormal(vec2 p, float t, float beat) {
    float folds = 1.32 + .46 * uParams.y;
    vec2 k = vec2(3.1, 1.7);
    vec2 m = vec2(-1.4, 3.65);
    vec2 n = vec2(1.7, -2.6);
    float a = dot(p, k) + .43 * t;
    float b = dot(p, m) - .56 * t;
    float c = dot(p, n) + .39 * t;
    float phase = folds * (p.x + .29 * p.y) + 1.65 * sin(b) + .53 * cos(c) + .28 * t;
    vec2 slope = .33 * k * cos(a) + .31 * m * cos(b + .5 * sin(a));
    slope += .25 * cos(phase) * (folds * vec2(1., .29) + 1.65 * m * cos(b) - .53 * n * sin(c));
    float crossfold = .7 * a - 1.25 * c + 1.05 * sin(b);
    slope += (.073 + .038 * beat) * cos(crossfold) * (.7 * k - 1.25 * n + 1.05 * m * cos(b));
    vec2 origin = p - vec2(.35 * uStereo.x, -.38);
    float distance = length(origin);
    float front = distance - 3.8 * uRipple.x;
    float wave = exp(-8. * front * front) * cos(front * 10.) * exp(-3. * uRipple.x);
    slope += .7 * uRipple.y * wave * origin / max(.05, distance);
    return normalize(vec3(-slope * .78, 1.));
}

void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    float t = iTime * .68;
    float angle = radians(uParams.w - 85.) * .62 + .13 * sin(t * .22);
    vec2 p = rotate(uv, angle) * (2.1 + .26 * uParams.z);
    float beat = min(1., uBeat);
    vec3 n = surfaceNormal(p, t, beat);
    vec3 sight = normalize(vec3(uv * .36, -1.));
    vec3 r = reflect(sight, n);
    float fresnel = pow(1. - max(dot(-sight, n), 0.), 2.8);
    float light = smoothstep(-.64, .70, r.y + r.x * .27);
    float softbox = exp(-7. * abs(r.y - .23 - .48 * r.x)) * smoothstep(-.76, .25, r.z);
    float strip = exp(-19. * abs(r.x + .32 - .65 * r.y)) * (.35 + .65 * smoothstep(-.60, .65, r.z));
    float glint = pow(max(dot(r, vec3(-.44, .54, .72)), 0.), 32.);
    vec3 color = mix(uColorA * .55, uColorB, light * light) * (.72 + .15 * uAudio.w);
    color += uColorC * (softbox * (.73 + .33 * beat) + fresnel * .26);
    color += uColorD * (strip * (.40 + .20 * uAudio.z) + glint * (.60 + .25 * beat));
    if (uParams.x == 1.) {
        vec3 film = .67 + .33 * cos(vec3(0., 2.1, 4.2) + 6. * light + 3. * fresnel + .25 * sin(p.y + t));
        color = color * film + film * fresnel * .18;
    }
    fragColor = vec4(color, 1.);
}
