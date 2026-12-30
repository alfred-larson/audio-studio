#define FULL_SURFACE_METAL
uniform highp sampler2D uLiquid;
uniform highp sampler2D uPrevious;
uniform float uFraction;

// Use the simulated height itself for 3D normals. The studio stays fixed
// while the material is transported by the velocity field.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
    vec2 uv = fragCoord / iResolution;
    vec4 ink = mix(texture(uPrevious, uv), texture(uLiquid, uv), uFraction);
    float relief = 12. + 1.1 * uParams.y + 2.5 * uBeat;
    vec3 n = normalize(vec3(ink.zw * relief, 1.));
    vec3 view = normalize(vec3((uv - .5) * vec2(.61, .82), -1.));
    vec3 r = reflect(view, n);
    r.xy = rotate(r.xy, radians(uParams.w - 90.) + .13 * uStereo.x);
    float f = pow(clamp(1. - dot(-view, n), 0., 1.), 2.6);
    // Shabon FX LiquidMetalBlob studio light, reflected in the advected normals.
    float horizon = r.y + .24 * r.x;
    float sky = smoothstep(-.32, .85, horizon);
    float box = exp(-5.4 * abs(horizon - .54)) * smoothstep(-.92, .37, r.z);
    float strip = exp(-14. * abs(r.x + .49 - .52 * r.y)) * smoothstep(-.6, .7, r.z);
    float glow = pow(max(dot(r, vec3(-.44, .54, .72)), 0.), 19.);
    float floorLight = exp(-9. * abs(horizon + .72)) * (.5 + .5 * r.x);
    vec3 color = mix(uColorA, uColorB, .07 + .86 * sky * sky) * (.6 + .5 * ink.x);
    color += uColorC * (box * (.72 + .15 * uAudio.z) + floorLight * .47 + f * .26);
    color += uColorD * (strip * .48 + glow * (.48 + .22 * min(uBeat, 1.)));
    if (uParams.x == 1.) {
        vec3 hue = .63 + .37 * cos(vec3(0., 2.1, 4.2) + 7. * ink.y + 4. * f + 2. * horizon);
        color = color * hue + mix(uColorD, uColorC, ink.y) * (.15 + uParams.z * f);
    } else if (uParams.x == 2. || uParams.y > 4.) {
        float bands = .5 + .5 * cos((horizon + 2.5 * ink.y) * (4. + uParams.y) + .3 * iTime);
        color += mix(uColorB, uColorC, bands) * (.33 + uParams.z) * bands * bands;
    }
    fragColor = vec4(color, 1.);
}
