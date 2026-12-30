#define FULL_SURFACE_METAL
uniform sampler2D uLiquid;

// Use the simulated height itself for 3D normals. The studio stays fixed
// while the material is transported by the velocity field.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = fragCoord / iResolution;
    vec2 size = vec2(textureSize(uLiquid, 0));
    vec2 dx = vec2(2.2 / size.x, 0.);
    vec2 dy = vec2(0., 2.2 / size.y);
    vec3 ink = texture(uLiquid, uv).rgb;
    float l = texture(uLiquid, uv - dx).x;
    float r = texture(uLiquid, uv + dx).x;
    float b = texture(uLiquid, uv - dy).x;
    float t = texture(uLiquid, uv + dy).x;
    float relief = 8.5 + .92 * uParams.y;
    vec3 n = normalize(vec3((l - r) * relief, (b - t) * relief, 1.));
    vec3 view = normalize(vec3((uv - .5) * vec2(.53, .68), -1.));
    vec3 reflectDir = reflect(view, n);
    float f = pow(1. - max(dot(-view, n), 0.), 2.6);
    float ceiling = smoothstep(-.40, .72, reflectDir.y - .23 * reflectDir.x);
    float box = exp(-6.5 * abs(reflectDir.y - .31 - .44 * reflectDir.x))
              * smoothstep(-.74, .41, reflectDir.z);
    float strip = exp(-23. * abs(reflectDir.x + .56 - .53 * reflectDir.y))
                * (.29 + .71 * smoothstep(-.37, .73, reflectDir.z));
    float glow = pow(max(dot(reflectDir, vec3(-.44, .54, .72)), 0.), 22.);
    float density = smoothstep(.08, .73, ink.x);
    vec3 dark = mix(uColorA * .78, uColorB * .52, .23 + .66 * ceiling);
    vec3 color = dark * (.52 + .42 * density);
    color += uColorC * (box * (.79 + .19 * uAudio.z) + f * .27);
    color += uColorD * (strip * .52 + glow * (.58 + .14 * min(uBeat, 1.)));
    if (uParams.x > .5) {
        vec3 hue = .71 + .29 * cos(vec3(0., 2.1, 4.2) + 10. * (ink.y - ink.z) + 6. * f);
        color = color * hue + mix(uColorB, uColorC, ink.y) * f * .23;
    }
    fragColor = vec4(color, 1.);
}
