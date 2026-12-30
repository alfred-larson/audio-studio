// Shabon FX GalaxySpiral and EventHorizon (MIT, Wrennly), merged mobile pass.
float dust(vec2 p) {
    return .57 * smoothField(p).b + .28 * smoothField(p * 2.1).b + .15 * smoothField(p * 4.35).b;
}
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = (fragCoord - .5 * iResolution) / min(iResolution.x, iResolution.y);
    float t = .25 * iTime;
    vec2 p = rotate(uv + vec2(.03, -.09), uParams.w + .12 * sin(t));
    bool eclipse = uParams.x > .5;
    float r = length(p);
    vec2 plane = p * vec2(1., eclipse ? 2.35 : 1.54);
    float disk = length(plane);
    float angle = atan(plane.y + .00001, plane.x);
    float spiral = angle - 2.8 * uParams.y * log(max(disk, .02)) + t;
    float arms = .5 + .5 * cos(uParams.z * spiral);
    vec2 drift = rotate(plane, .22 * t);
    float cloud = dust(drift * 8. + uDrift.xy);
    float belt = pow(arms, 4.) * exp(-2.2 * disk * disk) * (.44 + .65 * cloud);
    vec2 sky = uv + (eclipse ? p * .045 / (.04 + r * r) : vec2(.018 * sin(t)));
    vec2 cells = sky * 58.;
    vec4 cell = nodeAt(ivec2(floor(cells)));
    vec2 star = fract(cells) - (.24 + .52 * cell.ga);
    float chance = cell.b;
    float sparks = step(.954, chance) * exp(-200. * dot(star, star)) * (.3 + .7 * chance);
    vec3 color = uColorD + mix(uColorC, uColorB, cloud) * (belt * .67 + .13 * cloud);
    color += sparks * uColorA * (.7 + .28 * uAudio.z);
    if (eclipse) {
        float horizon = .18 + .027 * min(uBeat, 1.);
        float filament = exp(-abs(r - horizon) * 112.);
        float diskLight = exp(-abs(disk - .29) * 9.) * (.36 + .7 * cloud);
        float cover = smoothstep(horizon - .008, horizon + .005, r);
        color = mix(uColorD * .25, color + uColorB * diskLight, cover);
        color += uColorA * filament * (.82 + .28 * uAudio.z);
    } else {
        color += uColorA * exp(-disk * disk * 16.) * (.65 + .2 * uBeat);
    }
    fragColor = vec4(color, 1.);
}
