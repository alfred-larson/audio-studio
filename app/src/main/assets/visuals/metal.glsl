// Shabon FX LiquidMetalBlob (MIT, Wrennly), adapted for an audio-driven
// portrait scene. Analytic studio lighting replaces the original flat fill.
float softMin(float a, float b, float k) {
    float h = clamp(.5 + .5 * (b - a) / k, 0., 1.);
    return mix(b, a, h) - k * h * (1. - h);
}

float metalSdf(vec3 p, vec3 a, vec3 b, vec3 c, float swell) {
    vec3 scale = uParams.x > 1.5 ? vec3(1., .73, 1.) : vec3(.91, 1., 1.);
    float d = length(p * scale) - (.66 + swell);
    d = softMin(d, length(p - a) - (.38 + swell * .6), .39);
    d = softMin(d, length(p - b) - (.32 + swell * .42), .34);
    d = softMin(d, length(p - c) - .29, .33);
    return d + .038 * sin(4.5 * p.x + 2. * p.y) * cos(4.2 * p.z - p.y * 2.6);
}

void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    float t = .72 * iTime;
    float tilt = .24 * sin(t * .41) + .25 * uStereo.x;
    vec3 eye = vec3(.14 * sin(t * .85), .13 * cos(t * .55), 3.35);
    vec2 portrait = rotate(uv, tilt) * (1.12 + .1 * sin(t * .53));
    vec3 ray = normalize(vec3(portrait - vec2(.01, .045), -1.65));
    vec3 a = vec3(.56 * cos(t + .73), .71 * sin(t * .83 + .54), .24 * sin(t * 1.32));
    vec3 b = vec3(.61 * sin(t * .92 + 2.), -.61 * cos(t * .85 + .66), -.37 * sin(t + 2.));
    vec3 c = vec3(.49 * cos(t * .94 + 3.7), .68 * sin(t + 3.6), .49 * sin(t * .86 + 1.9));
    float swell = .1 * min(uBeat, 1.) + .045 * uAudio.x;
    float along = -dot(eye, ray);
    float width = length(eye + ray * along);
    vec3 color = uColorA * (.67 + .36 * exp(-.9 * dot(uv, uv)));
    color += .21 * uColorB * exp(-3.3 * dot(uv - vec2(-.37, .30), uv - vec2(-.37, .30)));
    color += .14 * uColorC * exp(-3.1 * dot(uv - vec2(.4, -.34), uv - vec2(.4, -.34)));

    if (width < 1.31) {
        float distance = along - sqrt(1.72 - width * width);
        float nearest = 1.;
        for (int step = 0; step < 32; ++step) {
            float d = metalSdf(eye + distance * ray, a, b, c, swell);
            nearest = min(nearest, d);
            if (d < .0012 || distance > along + 1.16) break;
            distance += max(d * .82, .0012);
        }
        float aa = 2.1 / min(iResolution.x, iResolution.y);
        float coverage = 1. - smoothstep(.0012, .0012 + aa, nearest);
        if (coverage > 0.) {
            vec3 p = eye + ray * distance;
            const vec2 e = vec2(.004, -.004);
            vec3 n = normalize(e.xyy * metalSdf(p + e.xyy, a, b, c, swell)
                             + e.yyx * metalSdf(p + e.yyx, a, b, c, swell)
                             + e.yxy * metalSdf(p + e.yxy, a, b, c, swell)
                             + e.xxx * metalSdf(p + e.xxx, a, b, c, swell));
            vec3 r = reflect(ray, n);
            float facing = max(dot(-ray, n), 0.);
            float fresnel = pow(1. - facing, 3.);
            float softbox = exp(-7. * abs(r.y - .26 - .38 * r.x)) * smoothstep(-.8, .2, r.z);
            float strip = exp(-26. * abs(r.x + .55 - .64 * r.y)) * smoothstep(-.6, .32, r.z);
            float fill = smoothstep(-.64, .86, r.y);
            float key = pow(max(dot(r, vec3(-.44, .54, .72)), 0.), 25.);
            vec3 reflected = mix(uColorA * .6, uColorB * .79, fill);
            reflected += softbox * uColorC * (.82 + .28 * uAudio.z) + strip * uColorD * .72;
            reflected += key * (.62 + .22 * min(uBeat, 1.)) + fresnel * uColorC * .34;
            if (uParams.x == 1.) {
                vec3 film = vec3(.53) + .47 * cos(vec3(0., 2.1, 4.2) + uParams.w * .068
                    + (1. - facing) * 9. + 2. * r.x + .27 * sin(t * .43));
                reflected = reflected * (.58 + .53 * film) + film * (softbox * .39 + fresnel * .26);
            }
            color = mix(color, reflected, coverage);
        }
    }
    fragColor = vec4(color, 1.);
}
