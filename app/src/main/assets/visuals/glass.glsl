#version 300 es
precision highp float;
// AndroidLiquidGlass, Copyright 2025 Kyant, Apache-2.0.
// RoundedRectRefractionWithDispersion and DefaultHighlight, adapted to the scene texture.
uniform sampler2D uScene;
uniform vec2 iResolution;
uniform vec4 uLayout;
flat in vec4 pane;
in vec2 local;
flat in vec4 clipRect;
flat in vec2 profile;
uniform vec2 uFade;
uniform vec4 uOptics; // refraction, dispersion, highlight strength, edge width
uniform sampler2D uFiltered;
out vec4 outColor;

vec3 rgb(vec2 coord) {
    vec2 uv = coord / uLayout.xy;
    return textureLod(uFiltered, vec2(uv.x, 1. - uv.y), 0.).rgb;
}

vec4 covered(vec3 color, vec2 uv, float coverage) {
    if (coverage < 1.) color = mix(textureLod(uScene, uv, 0.).rgb, color, coverage);
    return vec4(color, 1.);
}

// The same capsule as the UI lens, in logical dp.
vec3 smallLens(vec2 p, vec2 h, float radius) {
    vec2 q = abs(p) - h + radius;
    vec2 arc = max(q, vec2(0.));
    float l = length(arc);
    float d = l + min(0., max(q.x, q.y)) - radius;
    vec2 normal = l > .0001 ? arc / l : (q.x > q.y ? vec2(1., 0.) : vec2(0., 1.));
    normal *= sign(p);
    return vec3(normal, -d);
}

// Refraction converges quickly at the centre, where text remains still.
// Both the backdrop and particles are sampled along the same bent ray.
vec3 lensColor(vec2 coord, vec2 center, vec3 lens, vec2 h, float lift, vec4 glass) {
    float reach = clamp(h.y * .77, 4., 15.);
    float u = clamp(1. - lens.z / reach, 0., 1.);
    float edge = u * u;
    vec2 relative = (coord - center) / max(h, vec2(.1));
    vec2 ray = coord - (lens.xy + .26 * relative) * (min(h.y, 26.) * (.72 + .15 * lift) * glass.x * edge);
    vec3 color = rgb(ray);
    float split = glass.y * edge * (3.4 + 1.5 * lift);
    if (split > .01) {
        color.r = rgb(ray + lens.xy * split).r;
        color.b = rgb(ray - lens.xy * split).b;
    }
    return color;
}

void main() {
    vec2 uv = gl_FragCoord.xy / iResolution;
    if (pane.w == 0.) {
        outColor = textureLod(uScene, uv, 0.);
        return;
    }
    vec2 coord = vec2(uv.x, 1. - uv.y) * uLayout.xy;
    vec2 pixels = iResolution / uLayout.xy;
    vec2 center = pane.xy;
    vec2 at = profile.y >= 0. ? local + center : coord;
    if (at.x < clipRect.x || at.y < clipRect.y || at.x >= clipRect.z || at.y >= clipRect.w) discard;
    // Match the editor alpha mask, leaving the floating controls intact.
    float opacity = 1.;
    if (uFade.y > uFade.x && (profile.x < 0. || profile.y >= 0.))
        opacity -= smoothstep(uFade.x, uFade.y, coord.y);
    if (profile.y >= 0.) {
        vec3 lens = smallLens(local, pane.zw, profile.x);
        float d = lens.z * min(pixels.x, pixels.y);
        if (d < -.75) discard;
        outColor = covered(lensColor(coord, coord - local, lens, pane.zw, profile.y, uOptics), uv, opacity * smoothstep(-.75, .75, d));
        return;
    }
    vec2 p = local;
    vec2 h = pane.zw;
    float halfMin = min(h.x, h.y);
    float width = max(.01, min(uOptics.w, halfMin * .96));
    vec2 normal;
    float depth;
    float coverage = opacity;
    if (profile.x < 0. && 2. * h.x >= uLayout.x - .1) {
        // A bar only has one exposed edge. Its normal never flips halfway.
        normal = vec2(0., center.y < .5 * uLayout.y ? 1. : -1.);
        depth = h.y - normal.y * p.y;
    } else {
        vec2 side = h - abs(p);
        float radius = min(profile.x >= 0. ? profile.x : uLayout.z, halfMin);
        vec2 corner = max(vec2(radius) - side, vec2(0.));
        float radial = length(corner);
        float nearest = min(side.x, side.y);
        float exact = max(radius, nearest) - radial;
        // Blend only the silhouette. Neither the inner highlight nor the
        // content of the card is softened by this subpixel transition.
        float distancePx = exact * min(pixels.x, pixels.y);
        if (distancePx <= -.75) discard;
        coverage *= smoothstep(-.75, .75, distancePx);
        if (exact >= width || uOptics.w == 0.) {
            outColor = covered(rgb(coord), uv, coverage);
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
        outColor = covered(rgb(coord), uv, coverage);
        return;
    }
    // A wide rim changes the reach, never the clear center. The same
    // decreasing curve drives both bending and physical channel separation.
    float t = clamp(depth / width, 0., 1.);
    float edge = (1. - t) * (1. - t) / (1. + 2.45 * t);
    float bend = min(28., width * .92) * uOptics.x * edge;
    float split = uOptics.y * (3. + 3.5 * uOptics.x) * edge * (.6 + .4 * edge);

    // A weak curvature along the long axis also bends lines arriving
    // perpendicular to a flat edge. Ease it out at the rounded corners.
    vec2 tangent = vec2(-normal.y, normal.x);
    float along = dot(p / max(h, vec2(.1)), tangent);
    vec2 direction = normal - .54 * along * (1. - smoothstep(.57, 1., abs(along))) * tangent;

    // Gently compress offsets near the edge of the display instead of
    // stretching a single texel or wrapping it onto the opposite side.
    vec2 room = mix(coord, uLayout.xy - coord, step(vec2(0.), direction));
    vec2 span = abs(direction) * (bend + split) / max(room - .5 / pixels, vec2(.01));
    float extent = max(span.x, span.y);
    float ratio = extent * extent;
    vec2 axis = direction * inversesqrt(sqrt(1. + ratio * ratio));
    vec2 sampleDp = coord + axis * bend;
    vec3 color = rgb(sampleDp);
    if (split > .001) {
        color.r = rgb(sampleDp + axis * split).r;
        color.b = rgb(sampleDp - axis * split).b;
    }
    // A highly curved facet catches a short highlight. Longer edges pass
    // the local background colour through, including the separated channels.
    vec2 light = vec2(-.60, -.80);
    float lit = dot(normal, light);
    float falloff = 1. - .75 * abs(dot(p / max(h, vec2(.1)), vec2(-.8, .6)));
    float hot = lit * lit;
    hot = hot * hot * hot * max(falloff, 0.);
    float gloss = exp(-2.20 * max(depth, 0.));
    float brightness = max(max(color.r, color.g), color.b);
    vec3 reflection = mix(color / max(brightness, .24), vec3(1.), .20 + .56 * hot);
    float rim = uOptics.z * ((.16 + 1.9 * hot) * gloss + .22 * edge * hot);
    color *= 1. - uOptics.z * .16 * (1. - lit * lit) * edge;
    color += reflection * rim * (1. - .45 * brightness);
    outColor = covered(clamp(color, 0., 1.), uv, coverage);
}
