// Shabon FX ParticleField (MIT, Wrennly). Pan replaces pointer attraction;
// particle spread and light respond to the stereo signal.
void mainImage(out vec4 fragColor, in vec2 fragCoord) {
  vec2 uv = fragCoord / iResolution.xy;
  float aspect = iResolution.x / iResolution.y;
  vec2 uvA = vec2(uv.x * aspect, uv.y);

  float t = iTime * 0.15;

  vec2 mouseUv = vec2(.5 + .32 * uStereo.x, .5 + .19 * sin(t));
  mouseUv.x *= aspect;

  // Grid-based particle lookup
  float gridSize = uParams.x;
  vec2 gridUv = uvA * gridSize;
  vec2 cellId = floor(gridUv);

  vec3 glow = vec3(0.);

  // Check 3x3 neighborhood for closest particles
  for (int dx = -1; dx <= 1; dx++) {
    for (int dy = -1; dy <= 1; dy++) {
      vec2 neighbor = cellId + vec2(float(dx), float(dy));
      vec2 h = nodeAt(ivec2(neighbor)).ba;

      // Particle position within cell (animated)
      vec2 particlePos = neighbor + vec2(
        0.5 + 0.4 * sin(t * (1.0 + h.x * 2.0) + h.y * 6.28),
        0.5 + 0.4 * cos(t * (0.8 + h.y * 1.5) + h.x * 6.28)
      );

      // Mouse attraction
      vec2 particleWorld = particlePos / gridSize;
      float mouseDist = length(particleWorld - mouseUv);
      if (mouseDist < 0.15) {
        vec2 attract = (mouseUv - particleWorld) / max(.0001, mouseDist)
          * (1. - smoothstep(0., .15, mouseDist)) * (.16 + .14 * uAudio.x) / gridSize;
        particlePos += attract * gridSize;
      }

      // Distance from this pixel to the particle
      float d = length(gridUv - particlePos);

      // Soft glow falloff
      float size = uParams.y * (.25 + h.x * h.x) * (1. + uAudio.y * .4 + uBeat * .56);
      float brightness = (0.6 + h.y * 0.4);
      float twinkle = 0.7 + 0.3 * sin(iTime * (2.0 + h.x * 3.0) + h.y * 10.0);
      float core = 1. - smoothstep(0., size, d);
      float halo = exp(-d * 5.2 / uParams.w) * (.26 + .36 * uAudio.z + .24 * uBeat);
      // A discarded neighbour must contribute zero on the shared cell edge.
      vec2 distanceToCell = abs(gridUv - neighbor - .5);
      float support = 1. - smoothstep(1.18, 1.5, max(distanceToCell.x, distanceToCell.y));
      glow += support * brightness * twinkle * (core * uColorA + halo * mix(uColorB, uColorC, h.x));
    }
  }

  // Color composition (additive look)
  vec3 color = glow * (1.55 + .55 * uAudio.w);
  color += uColorD + mix(uColorB, uColorC, uv.y)
    * exp(-4. * abs(uv.y - .35 - .28 * sin(iTime * .15 + uv.x * 3.))) * uParams.z * .57;

  // Subtle depth variation — fade some particles
  color *= 0.7 + 0.3 * sin(uv.y * 3.14);

  fragColor = vec4(color, 1.0);
}
