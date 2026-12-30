// Shabon FX AuroraWaves (MIT, Wrennly). Adapted for portrait, stereo and DSP bands.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
  vec2 uv = fragCoord / iResolution.xy;
  float aspect = iResolution.x / iResolution.y;
  uv.x = (uv.x - .5) * aspect * 1.8 + .5;
  uv.y += (uv.x - .5) * uParams.w;

  float t = iTime * 0.2;
  vec3 color = vec3(0.0);
  int layers = int(uParams.x);
  float uIntensity = uParams.y + .24 * uAudio.x;

  for (int i = 0; i < 8; i++) {
    if (i >= layers) break;

    float fi = float(i);
    float layerOffset = fi * .65 / float(layers - 1);

    // Each layer has different wave parameters
    float wave = 0.0;
    wave += sin(uv.x * (2.0 + fi * 0.5) + t * (1.0 + fi * 0.2) + fi * 1.5) * 0.3;
    wave += sin(uv.x * (3.0 + fi * 0.3) - t * (0.8 + fi * 0.15) + fi * 2.7) * 0.2;
    wave += smoothField(vec2(uv.x * 2.0, fi * 10.0) + uDrift.xy).g * 0.15;

    // Vertical position of this aurora band
    float bandCenter = .16 + layerOffset + wave * uIntensity * (.41 + .11 * uBeat);
    bandCenter += .042 * sin(fi + t) * (uAudio.y + uStereo.y);

    // Soft aurora glow — gaussian-like falloff
    float dist = abs(uv.y - bandCenter);
    float glow = exp(-dist * dist * 195.0 * uParams.z) * (.7 - fi * .055);
    glow += exp(-dist * 94.) * (.62 + .5 * uAudio.z);
    glow += exp(-dist * 430.) * .5;

    // Shimmer effect
    float shimmer = smoothField(vec2(uv.x * 8.0, fi * 5.0) + uDrift.zw).g * 0.5 + 0.5;
    glow *= (.47 + shimmer * .68);

    // Color interpolation per layer
    float colorMix = (fi / float(layers - 1));
    vec3 layerColor;
    if (colorMix < 0.5) {
      layerColor = mix(uColorA, uColorB, colorMix * 2.0);
    } else {
      layerColor = mix(uColorB, uColorC, (colorMix - 0.5) * 2.0);
    }

    color += layerColor * glow * uIntensity;
  }

  // Add subtle vertical gradient (darker at bottom)
  color *= smoothstep(0.0, 0.3, uv.y) * 0.5 + 0.5;

  // Tone mapping to prevent blowout
  color = uColorD + 1.47 * color / (color + 1.0);

  fragColor = vec4(color, 1.0);
}
