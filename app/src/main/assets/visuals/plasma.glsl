// Shabon FX PlasmaWave (MIT, Wrennly). Added reactive light contours.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
  vec2 uv = fragCoord / iResolution.xy;
  float aspect = iResolution.x / iResolution.y;
  uv.x *= aspect;

  // Scale UV
  float uScale = uParams.x + .12 * uAudio.y;
  vec2 p = uv * uScale * 4.0;
  float t = iTime;

  // Classic plasma: superposition of sine waves at different frequencies/phases
  float v1 = sin(p.x * 1.0 + t * 1.3);
  float v2 = sin(p.y * 1.2 + t * 0.9);
  float v3 = sin((p.x + p.y) * 0.7 + t * 1.1 + uAudio.x * .4);
  float v4 = sin(length(p - vec2(aspect * 0.5, 0.5) * uScale * 4.0) * 1.5 + t * 0.7);

  // Additional wave for complexity
  float v5 = sin(p.x * 0.5 * sin(t * 0.3) + p.y * 0.5 * cos(t * 0.4) + t * 0.6);

  // Sum and normalize to 0..1
  float plasma = (v1 + v2 + v3 + v4 + v5) / 5.0;
  plasma = plasma * 0.5 + 0.5;

  // Three-color gradient mixing
  vec3 color;
  if (plasma < 0.33) {
    color = mix(uColorA, uColorB, plasma * 3.0);
  } else if (plasma < 0.66) {
    color = mix(uColorB, uColorC, (plasma - 0.33) * 3.0);
  } else {
    color = mix(uColorC, uColorA, (plasma - 0.66) * 3.0);
  }

  // Subtle brightness pulse
  float glow = 0.05 * sin(plasma * 6.2831853 + t * 2.0);
  float ridge = abs(fract(plasma * uParams.y + uParams.z + .08 * uStereo.x + .072 * uBeat) - .5);
  float light = uParams.w / (ridge + uParams.w);
  color = mix(uColorD, color, .09 + 1.45 * light) + glow;
  color += light * light * (.28 + .36 * uAudio.z);
  color += uColorB * exp(-abs(ridge - .065) * 120.) * .5;

  fragColor = vec4(color, 1.0);
}
