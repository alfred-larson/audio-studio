#define STATIC_BACKGROUND
void mainImage(out vec4 color, in vec2 pixel) {
    vec2 uv = pixel / iResolution;
    float t = uParams.x < .5 ? 0. : 1. - uv.y;
    if (uParams.x > 1.5) t = .5 * (uv.x + 1. - uv.y);
    if (uParams.x > 2.5) t = length(uv - .5) * 1.4;
    color = vec4(mix(uColorA, uColorB, clamp(t, 0., 1.)), 1.);
}
