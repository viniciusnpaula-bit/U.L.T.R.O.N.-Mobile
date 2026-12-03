#version 460 core

#include <flutter/runtime_effect.glsl>

uniform vec2 uResolution;
uniform float uTime;
uniform vec2 uCorePos;
uniform float uAudioLevel;
uniform float uShockProgress;
uniform vec3 uColor;

out vec4 fragColor;

float hash21(vec2 p) {
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}

void main() {
  vec2 res = max(uResolution, vec2(1.0));
  vec2 uv = FlutterFragCoord().xy / res;
  float aspect = res.x / res.y;

  // Aspect-corrected vector from fragment to interactive core position.
  vec2 delta = (uv - uCorePos) * vec2(aspect, 1.0);
  float dist = length(delta);
  vec2 dir = dist > 0.0001 ? delta / dist : vec2(0.0);

  float audio = clamp(uAudioLevel, 0.0, 1.0);
  float shock = clamp(uShockProgress, 0.0, 1.0);

  // Subtle radial gravitational warp toward core + propagating shockwave ring.
  float warp = exp(-dist * 3.1) * (0.042 + 0.036 * audio);
  float waveRadius = shock * 1.45;
  float waveBand = exp(-pow((dist - waveRadius) * 14.0, 2.0)) * (1.0 - shock);
  vec2 warpedUv = uv - dir * (warp + waveBand * 0.024);

  // Low-frequency organic drift so the grid breathes slowly in rest state.
  float t = uTime * 0.42;
  warpedUv.x += sin(warpedUv.y * 7.0 + t) * 0.0045;
  warpedUv.y += cos(warpedUv.x * 6.0 - t * 0.85) * 0.0045;

  // Coordinate space for crisp geometric obsidian lattice.
  vec2 gridCoord = warpedUv * vec2(aspect * 14.0, 14.0);
  vec2 cellFract = abs(fract(gridCoord - 0.5) - 0.5);
  float lineDist = min(cellFract.x, cellFract.y);
  float gridLine = 1.0 - smoothstep(0.016, 0.055, lineDist);

  // Node intersections highlighted near the core and shockwave front.
  float nodeDot = 1.0 - smoothstep(0.04, 0.11, length(cellFract));

  // Concentric resonance rings around uCorePos reactive to voice/TTS audio.
  float halo = exp(-dist * (2.6 - 0.65 * audio));
  float pulseRing = exp(-pow((dist - (0.22 + 0.09 * audio)) * 18.0, 2.0)) * (0.25 + 0.65 * audio);

  vec3 obsidianBg = vec3(0.027, 0.035, 0.051); // #07090D
  vec3 steelBase = vec3(0.145, 0.165, 0.188);  // #252A30
  vec3 hairlineTint = vec3(0.749, 0.780, 0.808); // #BFC7CE
  vec3 gridTint = mix(mix(steelBase, hairlineTint, 0.14), uColor, 0.24 + 0.46 * halo + 0.30 * waveBand);

  float gridIntensity = gridLine * (0.14 + 0.34 * halo + 0.42 * waveBand + 0.22 * audio);
  float nodeIntensity = nodeDot * (0.08 + 0.40 * halo + 0.48 * waveBand);
  float auraIntensity = halo * (0.11 + 0.14 * audio) + pulseRing * 0.18 + waveBand * 0.26;

  // Deep radial vignette to keep outer edges atmospheric and calm.
  float vignette = 1.0 - smoothstep(0.32, 1.12, dist * 0.88);
  float grain = (hash21(FlutterFragCoord().xy + vec2(uTime, 0.0)) - 0.5) * 0.008;

  vec3 color = obsidianBg
             + gridTint * gridIntensity
             + uColor * (nodeIntensity * 0.65 + auraIntensity)
             + vec3(grain);

  color *= mix(0.42, 1.0, vignette);
  fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
