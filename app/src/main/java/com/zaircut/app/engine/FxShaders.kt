package com.zaircut.app.engine

/**
 * GLSL ES 1.00 fragment shaders for clip effects, transitions and clip animations. Every shader
 * keeps the input alpha so it works in the single-layer and multi-layer (compositor) paths.
 * Uniforms: uTime = seconds since clip start x speed, uIntensity = 0..1, uProgress = transition
 * progress 0..1 across the cut (0.5 = the cut), uActive = 1 inside the transition window.
 */
object FxShaders {

    private const val HEADER = """#version 100
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uResolution;
varying vec2 vTexSamplingCoord;
uniform float uTime;
uniform float uIntensity;
uniform float uProgress;
uniform float uActive;
uniform vec2 uDir;
vec2 mirrorUv(vec2 uv) {
  vec2 m = mod(uv, 2.0);
  return mix(m, 2.0 - m, step(1.0, m));
}
vec4 tex(vec2 uv) { return texture2D(uTexSampler, mirrorUv(uv)); }
float rand(vec2 co) { return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453); }
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
float sobel(vec2 uv, vec2 px) {
  float tl = luma(texture2D(uTexSampler, uv + vec2(-px.x, px.y)).rgb);
  float t = luma(texture2D(uTexSampler, uv + vec2(0.0, px.y)).rgb);
  float tr = luma(texture2D(uTexSampler, uv + vec2(px.x, px.y)).rgb);
  float l = luma(texture2D(uTexSampler, uv + vec2(-px.x, 0.0)).rgb);
  float r = luma(texture2D(uTexSampler, uv + vec2(px.x, 0.0)).rgb);
  float bl = luma(texture2D(uTexSampler, uv + vec2(-px.x, -px.y)).rgb);
  float b = luma(texture2D(uTexSampler, uv + vec2(0.0, -px.y)).rgb);
  float br = luma(texture2D(uTexSampler, uv + vec2(px.x, -px.y)).rgb);
  float gx = -tl - 2.0 * l - bl + tr + 2.0 * r + br;
  float gy = -tl - 2.0 * t - tr + bl + 2.0 * b + br;
  return length(vec2(gx, gy));
}
float peakK() { return smoothstep(0.0, 1.0, 1.0 - abs(uProgress - 0.5) * 2.0); }
"""

    // ------------------------------------------------------------------------------- effects

    val EFFECTS: Map<String, String> = mapOf(
        "vignette" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 d = vTexSamplingCoord - 0.5;
  d.x *= uResolution.x / uResolution.y;
  float v = 1.0 - smoothstep(0.2, 0.9, length(d));
  gl_FragColor = vec4(c.rgb * mix(1.0, v, uIntensity), c.a);
}""",
        "blur" to """
void main() {
  vec2 px = (1.0 + uIntensity * 9.0) / uResolution;
  vec4 acc = vec4(0.0);
  for (int i = -2; i <= 2; i++) {
    for (int j = -2; j <= 2; j++) {
      acc += texture2D(uTexSampler, vTexSamplingCoord + vec2(float(i), float(j)) * px);
    }
  }
  gl_FragColor = acc / 25.0;
}""",
        "dream" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 px = 12.0 / uResolution;
  vec4 acc = vec4(0.0);
  for (int i = -2; i <= 2; i++) {
    for (int j = -2; j <= 2; j++) {
      acc += texture2D(uTexSampler, vTexSamplingCoord + vec2(float(i), float(j)) * px);
    }
  }
  vec3 b = acc.rgb / 25.0;
  vec3 screen = 1.0 - (1.0 - c.rgb) * (1.0 - b * 0.8);
  vec3 col = mix(c.rgb, screen * vec3(1.03, 1.0, 1.05) + 0.02, uIntensity);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), c.a);
}""",
        "duotone" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float l = luma(c.rgb);
  vec3 tone = mix(vec3(0.17, 0.05, 0.45), vec3(1.0, 0.58, 0.28), l);
  gl_FragColor = vec4(mix(c.rgb, tone, uIntensity), c.a);
}""",
        "negative" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(mix(c.rgb, 1.0 - c.rgb, uIntensity), c.a);
}""",
        "comic" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float edge = clamp(sobel(vTexSamplingCoord, 1.5 / uResolution) * 2.0, 0.0, 1.0);
  vec3 poster = floor(c.rgb * 5.0 + 0.5) / 5.0;
  vec3 comic = poster * (1.0 - smoothstep(0.3, 0.7, edge));
  gl_FragColor = vec4(mix(c.rgb, comic, uIntensity), c.a);
}""",
        "halftone" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float cell = mix(6.0, 18.0, uIntensity);
  vec2 p = vTexSamplingCoord * uResolution;
  vec2 rp = vec2(p.x + p.y, p.y - p.x) * 0.7071;
  vec2 cc = (floor(rp / cell) + 0.5) * cell;
  vec2 centerUv = vec2(cc.x - cc.y, cc.x + cc.y) * 0.7071 / uResolution;
  float l = luma(texture2D(uTexSampler, clamp(centerUv, 0.0, 1.0)).rgb);
  float d = length(rp - cc) / (cell * 0.5);
  float radius = sqrt(1.0 - l) * 1.15;
  float dotMask = 1.0 - smoothstep(radius - 0.12, radius + 0.12, d);
  vec3 ht = mix(vec3(0.98, 0.96, 0.9), c.rgb * 0.35, dotMask);
  gl_FragColor = vec4(mix(c.rgb, ht, uIntensity), c.a);
}""",
        "edge_neon" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float e = sobel(vTexSamplingCoord, 1.5 / uResolution);
  vec3 hue = 0.5 + 0.5 * cos(6.2831 * (uTime * 0.2 + vTexSamplingCoord.y * 0.5 + vec3(0.0, 0.33, 0.67)));
  vec3 neon = hue * clamp(e * 3.0, 0.0, 1.0);
  gl_FragColor = vec4(mix(c.rgb, neon, uIntensity), c.a);
}""",
        "pixelate" to """
void main() {
  float block = mix(4.0, 48.0, uIntensity);
  vec2 q = (floor(vTexSamplingCoord * uResolution / block) + 0.5) * block / uResolution;
  gl_FragColor = texture2D(uTexSampler, q);
}""",
        "shake" to """
void main() {
  float t = uTime;
  vec2 off = vec2(sin(t * 37.0) + sin(t * 23.0 + 1.3), cos(t * 31.0) + sin(t * 19.0 + 0.7)) * 0.01 * uIntensity;
  vec2 uv = (vTexSamplingCoord - 0.5) / (1.0 + 0.06 * uIntensity) + 0.5 + off;
  gl_FragColor = tex(uv);
}""",
        "zoom_pulse" to """
void main() {
  float p = fract(uTime * 1.2);
  float z = 1.0 + 0.12 * uIntensity * exp(-p * 7.0);
  gl_FragColor = tex((vTexSamplingCoord - 0.5) / z + 0.5);
}""",
        "zoom_blur" to """
void main() {
  vec2 dir = vTexSamplingCoord - 0.5;
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 12; i++) {
    float k = 1.0 - float(i) / 11.0 * 0.15 * uIntensity;
    acc += texture2D(uTexSampler, 0.5 + dir * k);
  }
  gl_FragColor = acc / 12.0;
}""",
        "strobe" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float f = exp(-fract(uTime * 2.0) * 9.0);
  gl_FragColor = vec4(clamp(c.rgb + f * 0.7 * uIntensity, 0.0, 1.0), c.a);
}""",
        "vhs" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  float line = floor(uv.y * uResolution.y / 2.0);
  float jitter = (rand(vec2(line, floor(uTime * 30.0))) - 0.5) * 0.004 * uIntensity;
  float wave = sin(uv.y * 30.0 + uTime * 3.0) * 0.002 * uIntensity;
  uv.x += jitter + wave;
  float shift = 0.005 * uIntensity;
  vec4 c = tex(uv);
  vec3 col = vec3(tex(uv + vec2(shift, 0.0)).r, c.g, tex(uv - vec2(shift, 0.0)).b);
  float scan = 0.9 + 0.1 * sin(uv.y * uResolution.y * 1.5);
  col *= mix(1.0, scan, uIntensity);
  col += (rand(uv * uResolution + uTime) - 0.5) * 0.08 * uIntensity;
  float l = luma(col);
  col = mix(col, vec3(l), 0.2 * uIntensity);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), c.a);
}""",
        "old_film" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  float frame = floor(uTime * 18.0);
  vec2 jitter = vec2(0.0, (rand(vec2(frame, 3.0)) - 0.5) * 0.004 * uIntensity);
  vec4 c = tex(uv + jitter);
  float l = luma(c.rgb);
  vec3 col = vec3(l * 1.07, l * 0.88, l * 0.68) * (1.0 + (rand(vec2(frame, 7.0)) - 0.5) * 0.12);
  float scratchX = rand(vec2(frame, 11.0));
  float scratch = (1.0 - smoothstep(0.0, 0.0015, abs(uv.x - scratchX))) * step(0.6, rand(vec2(frame, 13.0)));
  col = mix(col, vec3(0.95, 0.9, 0.8), scratch * 0.6);
  float dust = step(0.9985, rand(floor(uv * uResolution / 3.0) + frame));
  col = mix(col, vec3(0.1), dust);
  col *= 1.0 - smoothstep(0.35, 0.8, length(uv - 0.5)) * 0.6;
  col += (rand(uv * uResolution + frame) - 0.5) * 0.06;
  gl_FragColor = vec4(mix(c.rgb, clamp(col, 0.0, 1.0), uIntensity), c.a);
}""",
        "grain" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float n = rand(floor(vTexSamplingCoord * uResolution) + floor(uTime * 24.0) * 1.37) - 0.5;
  gl_FragColor = vec4(clamp(c.rgb + n * 0.3 * uIntensity, 0.0, 1.0), c.a);
}""",
        "crt" to """
void main() {
  vec2 uv = vTexSamplingCoord - 0.5;
  uv *= 1.0 + 0.15 * uIntensity * dot(uv, uv);
  uv += 0.5;
  vec4 c = texture2D(uTexSampler, clamp(uv, 0.0, 1.0));
  float inside = step(0.0, uv.x) * step(uv.x, 1.0) * step(0.0, uv.y) * step(uv.y, 1.0);
  float scan = 0.82 + 0.18 * sin(uv.y * uResolution.y * 3.14159);
  float px = mod(floor(uv.x * uResolution.x), 3.0);
  vec3 mask = vec3(px < 0.5 ? 1.0 : 0.85, (px > 0.5 && px < 1.5) ? 1.0 : 0.85, px > 1.5 ? 1.0 : 0.85);
  vec3 col = c.rgb * scan * mask * 1.15;
  col *= 1.0 - 0.4 * smoothstep(0.3, 0.75, length(uv - 0.5));
  gl_FragColor = vec4(mix(c.rgb, clamp(col, 0.0, 1.0) * inside, uIntensity), c.a);
}""",
        "glitch" to """
void main() {
  float t = floor(uTime * 12.0);
  float burst = step(0.6, rand(vec2(t, 1.0)));
  float blockY = floor(vTexSamplingCoord.y * 12.0);
  float off = (rand(vec2(blockY, t)) - 0.5) * 0.12 * burst * uIntensity * step(0.5, rand(vec2(blockY * 3.0, t)));
  vec2 uv = vTexSamplingCoord + vec2(off, 0.0);
  float s = 0.015 * uIntensity * (0.3 + burst);
  vec4 c = tex(uv);
  gl_FragColor = vec4(tex(uv + vec2(s, 0.0)).r, c.g, tex(uv - vec2(s, 0.0)).b, c.a);
}""",
        "rgb_split" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  vec2 dir = (uv - 0.5) * 0.03 * uIntensity;
  vec4 c = texture2D(uTexSampler, uv);
  gl_FragColor = vec4(tex(uv + dir).r, c.g, tex(uv - dir).b, c.a);
}""",
        "light_leak" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 p = vTexSamplingCoord;
  float t = uTime * 0.35;
  float a = 1.0 - smoothstep(0.0, 0.75, distance(p, vec2(0.15 + 0.25 * sin(t), 0.85 + 0.15 * cos(t * 1.3))));
  float b = 1.0 - smoothstep(0.0, 0.6, distance(p, vec2(0.9 + 0.15 * cos(t * 0.7), 0.25 + 0.25 * sin(t * 0.9))));
  vec3 leak = (vec3(1.0, 0.45, 0.12) * a + vec3(1.0, 0.25, 0.55) * b * 0.8) * 0.85 * uIntensity;
  vec3 col = 1.0 - (1.0 - c.rgb) * (1.0 - clamp(leak, 0.0, 1.0));
  gl_FragColor = vec4(col, c.a);
}""",
        "spotlight" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec2 p = vTexSamplingCoord - 0.5;
  p.x *= uResolution.x / uResolution.y;
  vec2 center = vec2(0.18 * sin(uTime * 0.6), 0.12 * cos(uTime * 0.8));
  float light = 1.0 - smoothstep(0.12, 0.45, length(p - center));
  vec3 col = c.rgb * mix(1.0 - 0.75 * uIntensity, 1.15, light);
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), c.a);
}""",
        "rainbow" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  vec3 hue = 0.5 + 0.5 * cos(6.2831 * (vTexSamplingCoord.x * 0.8 + vTexSamplingCoord.y * 0.4 - uTime * 0.25 + vec3(0.0, 0.33, 0.67)));
  vec3 col = 1.0 - (1.0 - c.rgb) * (1.0 - hue * 0.45 * uIntensity);
  gl_FragColor = vec4(col, c.a);
}""",
        "wave" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  uv.x += sin(uv.y * 18.0 + uTime * 4.0) * 0.012 * uIntensity;
  uv.y += cos(uv.x * 14.0 + uTime * 3.0) * 0.008 * uIntensity;
  gl_FragColor = tex(uv);
}""",
        "fisheye" to """
void main() {
  float aspect = uResolution.x / uResolution.y;
  vec2 p = vTexSamplingCoord - 0.5;
  p.x *= aspect;
  float r = length(p);
  float f = pow(max(r, 0.0001) / 0.5, 0.7);
  vec2 q = p * mix(1.0, f, uIntensity);
  q.x /= aspect;
  gl_FragColor = tex(q + 0.5);
}""",
        "kaleido" to """
void main() {
  float aspect = uResolution.x / uResolution.y;
  vec2 p = vTexSamplingCoord - 0.5;
  p.x *= aspect;
  float r = length(p);
  float a = atan(p.y, p.x) + uTime * 0.2;
  float n = floor(3.0 + uIntensity * 6.0);
  float seg = 6.2831853 / n;
  a = mod(a, seg);
  a = abs(a - seg * 0.5);
  vec2 q = vec2(cos(a), sin(a)) * r;
  q.x /= aspect;
  gl_FragColor = tex(q + 0.5);
}""",
        "mirror" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  uv.x = 0.5 - abs(uv.x - 0.5);
  gl_FragColor = texture2D(uTexSampler, uv);
}""",
        "split2" to """
void main() {
  vec2 uv = vTexSamplingCoord;
  uv.y = 0.25 + fract(uv.y * 2.0) * 0.5;
  gl_FragColor = texture2D(uTexSampler, uv);
}""",
        "split4" to """
void main() {
  gl_FragColor = texture2D(uTexSampler, fract(vTexSamplingCoord * 2.0));
}""",
        "split9" to """
void main() {
  gl_FragColor = texture2D(uTexSampler, fract(vTexSamplingCoord * 3.0));
}""",
        "snow" to """
float layer(vec2 st, float scale, float speed, float seed) {
  st.y += uTime * speed;
  st.x += sin(st.y * 2.0 + seed) * 0.05;
  vec2 g = floor(st * scale);
  vec2 f = fract(st * scale);
  float r = rand(g + seed);
  vec2 c = vec2(0.25) + 0.5 * vec2(rand(g + seed + 1.7), rand(g + seed + 3.1));
  float d = length(f - c);
  return step(0.75, r) * (1.0 - smoothstep(0.05, 0.15, d));
}
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float aspect = uResolution.x / uResolution.y;
  vec2 st = vec2(vTexSamplingCoord.x * aspect, vTexSamplingCoord.y);
  float s = layer(st, 10.0, 0.08, 1.0) + layer(st, 18.0, 0.05, 7.0) * 0.7 + layer(st, 30.0, 0.03, 13.0) * 0.5;
  gl_FragColor = vec4(mix(c.rgb, vec3(1.0), clamp(s, 0.0, 1.0) * uIntensity), c.a);
}""",
        "sparkles" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float aspect = uResolution.x / uResolution.y;
  vec2 st = vec2(vTexSamplingCoord.x * aspect, vTexSamplingCoord.y) * 14.0;
  vec2 g = floor(st);
  vec2 f = fract(st) - 0.5;
  float r = rand(g);
  float tw = 0.5 + 0.5 * sin(uTime * (2.0 + r * 4.0) + r * 6.2831);
  float star = max(0.0, 1.0 - abs(f.x) * 14.0) * max(0.0, 1.0 - abs(f.y) * 3.0)
             + max(0.0, 1.0 - abs(f.y) * 14.0) * max(0.0, 1.0 - abs(f.x) * 3.0);
  float s = step(0.85, r) * star * pow(tw, 3.0);
  s *= smoothstep(0.3, 0.8, luma(c.rgb)) * 0.6 + 0.4;
  vec3 col = c.rgb + vec3(1.0, 0.95, 0.8) * clamp(s, 0.0, 1.0) * uIntensity;
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), c.a);
}""",
        "bokeh" to """
void main() {
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float aspect = uResolution.x / uResolution.y;
  vec2 st = vec2(vTexSamplingCoord.x * aspect, vTexSamplingCoord.y);
  vec3 acc = vec3(0.0);
  for (int i = 0; i < 14; i++) {
    float fi = float(i);
    vec2 pos = vec2(rand(vec2(fi, 1.0)) * aspect, fract(rand(vec2(fi, 2.0)) + uTime * (0.02 + 0.03 * rand(vec2(fi, 3.0)))));
    float rad = 0.03 + 0.07 * rand(vec2(fi, 4.0));
    float disk = 1.0 - smoothstep(rad * 0.85, rad, length(st - pos));
    vec3 col = 0.5 + 0.5 * cos(6.2831 * (rand(vec2(fi, 5.0)) + vec3(0.0, 0.33, 0.67)));
    acc += col * disk * 0.35;
  }
  vec3 outc = 1.0 - (1.0 - c.rgb) * (1.0 - clamp(acc * uIntensity, 0.0, 1.0));
  gl_FragColor = vec4(outc, c.a);
}""",
    ).mapValues { HEADER + it.value }

    // ---------------------------------------------------------------------------- transitions

    private const val PASS = "if (uActive < 0.5) { gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord); return; }"

    val TRANSITIONS: Map<String, String> = mapOf(
        "fade_black" to """
void main() {
  $PASS
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(c.rgb * (1.0 - peakK()), c.a);
}""",
        "fade_white" to """
void main() {
  $PASS
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(mix(c.rgb, vec3(1.0), peakK()), c.a);
}""",
        "flash" to """
void main() {
  $PASS
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float f = pow(max(0.0, 1.0 - abs(uProgress - 0.5) * 2.0), 3.0);
  vec3 col = mix(clamp(c.rgb * (1.0 + 2.0 * f), 0.0, 1.0), vec3(1.0), f * f);
  gl_FragColor = vec4(col, c.a);
}""",
        "zoom_in" to """
void main() {
  $PASS
  float k = peakK();
  vec2 d = (vTexSamplingCoord - 0.5) / (1.0 + 2.0 * k * k);
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 8; i++) {
    acc += tex(0.5 + d * (1.0 - float(i) * 0.03 * k));
  }
  gl_FragColor = acc / 8.0;
}""",
        "zoom_out" to """
void main() {
  $PASS
  float k = peakK();
  vec2 d = (vTexSamplingCoord - 0.5) * (1.0 + 1.5 * k);
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 8; i++) {
    acc += tex(0.5 + d * (1.0 + float(i) * 0.03 * k));
  }
  gl_FragColor = acc / 8.0;
}""",
        "spin" to """
void main() {
  $PASS
  float k = peakK();
  float sgn = uProgress < 0.5 ? 1.0 : -1.0;
  float ang = sgn * k * k * 3.14159;
  float aspect = uResolution.x / uResolution.y;
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 8; i++) {
    float a = ang * (1.0 - float(i) * 0.04);
    vec2 p = vTexSamplingCoord - 0.5;
    p.x *= aspect;
    p = vec2(p.x * cos(a) - p.y * sin(a), p.x * sin(a) + p.y * cos(a));
    p /= (1.0 + 0.6 * k);
    p.x /= aspect;
    acc += tex(p + 0.5);
  }
  gl_FragColor = acc / 8.0;
}""",
        "slide" to """
void main() {
  $PASS
  float k = peakK();
  float sgn = uProgress < 0.5 ? 1.0 : -1.0;
  vec2 off = uDir * sgn * k * k;
  vec4 acc = vec4(0.0);
  for (int i = 0; i < 10; i++) {
    acc += tex(vTexSamplingCoord + off + uDir * (float(i) / 9.0 - 0.5) * 0.25 * k);
  }
  gl_FragColor = acc / 10.0;
}""",
        "blur" to """
void main() {
  $PASS
  float k = peakK();
  vec2 px = (1.0 + k * 20.0) / uResolution;
  vec4 acc = vec4(0.0);
  for (int i = -2; i <= 2; i++) {
    for (int j = -2; j <= 2; j++) {
      acc += tex(vTexSamplingCoord + vec2(float(i), float(j)) * px);
    }
  }
  gl_FragColor = acc / 25.0;
}""",
        "pixelate" to """
void main() {
  $PASS
  float k = peakK();
  float block = 1.0 + k * k * 64.0;
  vec2 q = (floor(vTexSamplingCoord * uResolution / block) + 0.5) * block / uResolution;
  gl_FragColor = texture2D(uTexSampler, clamp(q, 0.0, 1.0));
}""",
        "glitch" to """
void main() {
  $PASS
  float k = peakK();
  float seed = floor(uProgress * 40.0);
  float band = floor(vTexSamplingCoord.y * 16.0);
  float off = (rand(vec2(band, seed)) - 0.5) * 0.2 * k * step(0.4, rand(vec2(band * 1.7, seed)));
  vec2 uv = vTexSamplingCoord + vec2(off, 0.0);
  float sp = 0.03 * k;
  vec4 c = tex(uv);
  vec3 col = vec3(tex(uv + vec2(sp, 0.0)).r, c.g, tex(uv - vec2(sp, 0.0)).b);
  col = mix(col, vec3(rand(uv * uResolution + seed)), 0.15 * k);
  gl_FragColor = vec4(col, c.a);
}""",
        "shake" to """
void main() {
  $PASS
  float k = peakK();
  float seed = floor(uProgress * 60.0);
  vec2 off = vec2(rand(vec2(seed, 1.0)) - 0.5, rand(vec2(seed, 2.0)) - 0.5) * 0.08 * k;
  gl_FragColor = tex((vTexSamplingCoord - 0.5) / (1.0 + 0.1 * k) + 0.5 + off);
}""",
        "burn" to """
void main() {
  $PASS
  float k = peakK();
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  float blob = 1.0 - smoothstep(0.0, 0.9, max(0.0, distance(vTexSamplingCoord, vec2(0.85, 0.2)) - k * 0.6));
  vec3 burnCol = vec3(1.0, 0.55, 0.15) * blob * 1.6 * k;
  vec3 col = 1.0 - (1.0 - c.rgb) * (1.0 - clamp(burnCol, 0.0, 1.0));
  col = mix(col, vec3(1.0, 0.95, 0.85), smoothstep(0.75, 1.0, k));
  gl_FragColor = vec4(col, c.a);
}""",
        "iris" to """
void main() {
  $PASS
  float k = peakK();
  float aspect = uResolution.x / uResolution.y;
  vec2 p = vTexSamplingCoord - 0.5;
  p.x *= aspect;
  float radius = (1.0 - k) * length(vec2(0.5 * aspect, 0.5));
  float m = 1.0 - smoothstep(radius - 0.01, radius + 0.01, length(p));
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(c.rgb * m, c.a);
}""",
        "blinds" to """
void main() {
  $PASS
  float k = peakK();
  float m = step(k, fract(vTexSamplingCoord.y * 8.0));
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(c.rgb * m, c.a);
}""",
        "noise" to """
void main() {
  $PASS
  float k = peakK();
  float n = rand(floor(vTexSamplingCoord * uResolution / 4.0));
  float m = step(k, n * 0.999 + 0.0005);
  vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
  gl_FragColor = vec4(c.rgb * m, c.a);
}""",
    ).mapValues { HEADER + it.value }

    /** Shader id and direction for a transition id from [TransitionCatalog]. */
    fun transitionShader(id: String): Pair<String, FloatArray>? = when (id) {
        "slide_left" -> "slide" to floatArrayOf(1f, 0f)
        "slide_right" -> "slide" to floatArrayOf(-1f, 0f)
        "slide_up" -> "slide" to floatArrayOf(0f, -1f)
        "slide_down" -> "slide" to floatArrayOf(0f, 1f)
        else -> if (TRANSITIONS.containsKey(id)) id to floatArrayOf(0f, 0f) else null
    }

    // ------------------------------------------------------------------------- clip animation

    /** Alpha (fade), blur, glitch and wipe for video/image clip animations. */
    val ANIM: String = HEADER + """
uniform float uAlpha;
uniform float uBlur;
uniform float uGlitch;
uniform float uWipe;
uniform float uMulti;
void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 c = texture2D(uTexSampler, uv);
  if (uBlur > 0.001) {
    vec2 px = (uBlur * 14.0) / uResolution;
    vec4 acc = vec4(0.0);
    for (int i = -2; i <= 2; i++) {
      for (int j = -2; j <= 2; j++) {
        acc += texture2D(uTexSampler, uv + vec2(float(i), float(j)) * px);
      }
    }
    c = acc / 25.0;
  }
  if (uGlitch > 0.001) {
    float sp = 0.025 * uGlitch;
    c = vec4(texture2D(uTexSampler, uv + vec2(sp, 0.0)).r, c.g, texture2D(uTexSampler, uv - vec2(sp, 0.0)).b, c.a);
  }
  float a = clamp(uAlpha, 0.0, 1.0) * (1.0 - smoothstep(uWipe, uWipe + 0.02, uv.x));
  if (uMulti > 0.5) {
    gl_FragColor = vec4(c.rgb, c.a * a);
  } else {
    gl_FragColor = vec4(c.rgb * a, c.a);
  }
}"""

    /** All shader sources, for the compile check in the instrumented tests. */
    fun all(): Map<String, String> =
        EFFECTS.mapKeys { "effect:" + it.key } + TRANSITIONS.mapKeys { "transition:" + it.key } + mapOf("anim" to ANIM)
}
