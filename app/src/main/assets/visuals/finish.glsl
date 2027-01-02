// Modified from AndroidX Media3 fragment_shader_oetf_es3.glsl, Apache-2.0.
// Copyright 2022 The Android Open Source Project.
// Only the background surface is HDR. Convert linear sRGB to BT.2020 and
// reserve a second stop of light for highlights before ST 2084 encoding.
#ifdef OUTPUT_HDR
vec3 toPQ(vec3 srgb) {
    vec3 linear = mix(srgb / 12.92, pow((srgb + .055) / 1.055, vec3(2.4)),
                      step(vec3(.04045), srgb));
    const mat3 to2020 = mat3(.627404, .069097, .016392,
                              .329283, .919540, .088013,
                              .043313, .011363, .895595);
    float peak = max(linear.r, max(linear.g, linear.b));
    float gain = 1. + smoothstep(.47, 1.15, peak);
    vec3 nits = min(vec3(406.), (to2020 * linear) * (203. * gain));
#ifdef OUTPUT_HLG
    vec3 scene = pow(nits / 1000., vec3(1. / 1.2));
    return mix(sqrt(3. * scene), .17883277 * log(max(12. * scene - .28466892, .0001)) + .55991073,
               step(vec3(1. / 12.), scene));
#else
    vec3 p = pow(nits / 10000., vec3(2610. / 16384.));
    p = (3424. / 4096. + 2413. / 128. * p) / (1. + 2392. / 128. * p);
    return pow(p, vec3(2523. / 32.));
#endif
}
#endif

vec3 grade(vec3 source, vec2 uv) {
    float peak = max(source.r, max(source.g, source.b));
    float value = .56 * peak + dot(source, vec3(.12, .23, .09));
    float phase = dot(source, vec3(.66, -.28, -.38)) + .26 * (uv.x - uv.y);
#ifdef FLOW_SURFACE
    phase += .09 * uFlow.w;
#else
    phase += .09 * uAudio.y;
#endif
    vec3 tint = mix(uTints[2], uTints[0], smoothstep(-.5, .5, phase));
    tint = mix(tint, uTints[1], smoothstep(.16, .95, value + .32 * phase));
    vec3 themed = mix(tint, vec3(1.), .74 * smoothstep(.76, 1.23, value)) * value;
#ifdef FULL_SURFACE_METAL
    vec3 color = mix(source, themed, .45 * uGrade.x);
#else
    vec3 color = mix(source, themed, .83 * uGrade.x);
#endif
    vec3 gray = vec3(dot(color, vec3(1./3.)));
    return gray + (color - gray) * uGrade.y + cross(vec3(.57735027), color) * uGrade.z;
}

void main() {
#ifdef STATIC_BACKGROUND
    mainImage(outColor, gl_FragCoord.xy);
#else
    vec2 uv = gl_FragCoord.xy / iResolution - .5;
#if !defined(FULL_SURFACE_METAL) && !defined(FLOW_SURFACE)
    uv.x -= .084 * uStereo.x;
    uv.x *= 1. - .082 * uStereo.y;
    uv *= 1. - .055 * uAudio.x - .115 * uBeat;
    uv.y += .031 * uAudio.y * sin(uv.x * 7. + iTime);
#endif
    vec4 result;
    mainImage(result, (uv + .5) * iResolution);
    vec3 color = grade(max(vec3(0.), result.rgb), uv);
#ifdef FLOW_SURFACE
    color *= .85 + .14 * uFlow.w;
    color += color * color * (.07 * uFlow.w);
#else
    color *= .85 + .26 * uAudio.w + .13 * uBeat;
    color += color * color * (.13 * uAudio.z);
#endif
    color *= 1. - .48 * dot(uv, uv);
    color = min(color, .78) + .3 * (1. - exp(-max(color - .78, 0.) * 3.33));
    // Color banding fix from Paper Shaders' shader-utils.ts.
    float dither = fract(sin(dot(.014 * gl_FragCoord.xy, vec2(12.9898,78.233))) * 43758.5453) - .5;
#ifdef OUTPUT_HDR
    color = toPQ(max(color, vec3(0.))) + dither / 1024.;
#else
    color += dither / 256.;
#endif
    outColor = vec4(clamp(color, 0., 1.), 1.);
#endif
}
