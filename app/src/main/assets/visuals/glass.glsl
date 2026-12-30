#version 300 es
precision highp float;
// AndroidLiquidGlass, Copyright 2025 Kyant, Apache-2.0.
// RoundedRectRefractionWithDispersion and DefaultHighlight, adapted to the scene texture.
uniform sampler2D uScene;
uniform vec2 iResolution;
uniform vec4 uLayout;
uniform vec4 uPanels[16];
uniform vec2 uClip[16];
uniform vec4 uLean;
uniform vec3 uUnrotate;
uniform vec4 uOptics; // refraction, dispersion, highlight strength, edge width
uniform float uBlur; // radius in scene pixels
out vec4 outColor;

vec3 rgb(vec2 coord) {
    vec2 uv = coord / uLayout.xy;
    uv.y = 1. - uv.y;
    if (uBlur <= 0.) return textureLod(uScene, uv, 0.).rgb;
    // Sample a filtered pyramid so even a large radius has a fixed tap count.
    // Bilinear sampling and fractional LOD keep changes continuous as you drag.
    float level = max(0., log2(max(1., uBlur * .88)));
    vec2 d = vec2(uBlur * .38) / vec2(textureSize(uScene, 0));
    return .25 * (textureLod(uScene, uv + d, level).rgb
                + textureLod(uScene, uv - d, level).rgb
                + textureLod(uScene, uv + vec2(d.x, -d.y), level).rgb
                + textureLod(uScene, uv + vec2(-d.x, d.y), level).rgb);
}

void main() {
    vec2 uv = gl_FragCoord.xy / iResolution;
    vec2 coord = vec2(uv.x, 1. - uv.y) * uLayout.xy;
    vec2 pixels = iResolution / uLayout.xy;
    for (int i = 0; i < int(uLayout.w); ++i) {
        if (coord.y < uClip[i].x || coord.y >= uClip[i].y) continue;
        vec2 center = uPanels[i].xy;
        vec2 p = coord - center;
        vec2 h = uPanels[i].zw;
        if (any(greaterThan(abs(p), h + 12.))) continue;
        if (2. * h.x < uLayout.x - .1) {
            p -= uLean.xy;
            float extent = max(1., max(h.x, h.y) / 190.);
            p = vec2(dot(p, uUnrotate.xy), p.y * uUnrotate.z);
            p /= 1. - dot(p, uLean.zw) / (extent * extent);
        }
        if (any(greaterThan(abs(p), h))) continue;
        float halfMin = min(h.x, h.y);
        float width = max(.01, min(uOptics.w, halfMin * .96));
        vec2 normal;
        float depth;
        if (2. * h.x >= uLayout.x - .1) {
            // A bar only has one exposed edge. Its normal never flips halfway.
            normal = vec2(0., center.y < .5 * uLayout.y ? 1. : -1.);
            depth = h.y - normal.y * p.y;
        } else {
            vec2 side = h - abs(p);
            float radius = min(uLayout.z, halfMin);
            vec2 corner = max(vec2(radius) - side, vec2(0.));
            float radial = length(corner);
            float nearest = min(side.x, side.y);
            float exact = max(radius, nearest) - radial;
            if (exact < 0.) continue;
            if (exact >= width || uOptics.w == 0.) {
                if (uBlur <= 0.) continue;
                outColor = vec4(rgb(coord), 1.);
                return;
            }

            // Preserve the real rounded silhouette. Further inside, replace the
            // nearest-side switch by a smooth minimum and one continuous normal.
            float k = max(.75, min(.45 * width, .42 * (side.x + side.y)));
            float delta = side.y - side.x;
            float reach = max(0., k - abs(delta));
            float rounded = nearest - (.25 * reach * reach) / k;
            float spanK = min(max(14., width * .8), 26. + .5 * (side.x + side.y));
            float alongX = smoothstep(-spanK, spanK, delta);
            vec2 soft = vec2(alongX, 1. - alongX);
            float arc = smoothstep(0., max(.75, radius * .72), radial);
            vec2 outward = mix(soft, corner / max(radial, .0001), arc * smoothstep(0., 12., radius));
            normal = sign(p) * normalize(outward) * smoothstep(vec2(0.), vec2(1.25), abs(p));
            float inner = 1. - smoothstep(.55 * width, width, exact);
            depth = mix(exact, rounded, (1. - arc) * inner);
        }
        if (depth >= width || uOptics.w == 0.) {
            if (uBlur <= 0.) continue;
            outColor = vec4(rgb(coord), 1.);
            return;
        }
        // A wide rim changes the reach, never the clear center. The same
        // decreasing curve drives both bending and physical channel separation.
        float t = clamp(depth / width, 0., 1.);
        float edge = (1. - t) * (1. - t) / (1. + 2.45 * t);
        float bend = 36. * uOptics.x * edge;
        float split = uOptics.y * (12. + 7. * uOptics.x) * edge * (.6 + .4 * edge);

        // Gently compress offsets near the edge of the display instead of
        // stretching a single texel or wrapping it onto the opposite side.
        vec2 room = mix(coord, uLayout.xy - coord, step(vec2(0.), normal));
        vec2 span = abs(normal) * (bend + split) / max(room - .5 / pixels, vec2(.01));
        float extent = max(span.x, span.y);
        float ratio = extent * extent;
        vec2 axis = normal * inversesqrt(sqrt(1. + ratio * ratio));
        vec2 sampleDp = coord + axis * bend;
        vec3 color = rgb(sampleDp);
        if (split > .001) {
            color.r = rgb(sampleDp + axis * split).r;
            color.b = rgb(sampleDp - axis * split).b;
        }
        float light = abs(dot(normal, vec2(-.57, -.82)));
        float rim = uOptics.z * light * light * edge * exp(-1.3 * max(depth, 0.));
        outColor = vec4(min(vec3(1.), color + rim), 1.);
        return;
    }
    outColor = textureLod(uScene, uv, 0.);
}
