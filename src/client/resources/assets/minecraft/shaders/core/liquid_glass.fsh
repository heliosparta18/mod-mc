#version 150

uniform sampler2D Sampler0;
uniform vec2 ScreenSize;
uniform vec4 PanelRect;
uniform vec4 GlassParams;
uniform vec4 TintColor;
uniform vec4 RimParams;

in vec2 texCoord0;
in vec4 vertexColor;

out vec4 fragColor;

float sdRR(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + vec2(r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

vec2 gradRR(vec2 p, vec2 b, float r) {
    vec2 e = vec2(0.5, 0.0);
    return normalize(vec2(
        sdRR(p + e.xy, b, r) - sdRR(p - e.xy, b, r),
        sdRR(p + e.yx, b, r) - sdRR(p - e.yx, b, r)
    ) + 1e-5);
}

float field(vec2 p, vec2 b, float r, out vec2 n) {
    if (r > min(b.x, b.y) - 1.0) {
        n = gradRR(p, b, r);
        return max(-sdRR(p, b, r), 0.0);
    }
    float K = max(0.42 * r, 1.0);
    vec2 e = max(b - abs(p), 0.0);
    float m = min(e.x, e.y);
    vec2 w = exp(-(e - m) / K);
    n = normalize(vec2(p.x >= 0.0 ? w.x : -w.x, p.y >= 0.0 ? w.y : -w.y));
    return max(m - K * log(w.x + w.y), 0.0);
}

vec3 sampleBg(vec2 px) {
    return texture(Sampler0, clamp(px / ScreenSize, vec2(0.001), vec2(0.999))).rgb;
}

vec3 envAt(vec3 rw, vec2 px, float guiScale) {
    vec3 c = sampleBg(px + rw.xy * 45.0 * guiScale) * 0.78;
    c += vec3(1.0) * pow(max(dot(rw, normalize(vec3(-0.5, 0.62, 0.6))), 0.0), 24.0) * 1.1;
    c += vec3(0.9) * pow(max(dot(rw, normalize(vec3(0.55, -0.5, 0.67))), 0.0), 40.0) * 0.45;
    return c;
}

void main() {
    vec2 p = gl_FragCoord.xy - PanelRect.xy;
    vec2 b = PanelRect.zw;
    float r = max(1.0, GlassParams.x);
    float rawDist = sdRR(p, b, r);

    float aa = 1.0 - smoothstep(-1.0, 0.75, rawDist);
    if (aa <= 0.001) {
        discard;
    }

    float guiScale = max(1.0, RimParams.w);
    float hmin = max(1.0, min(b.x, b.y));
    vec2 n;
    float fd = max(field(p, b, r, n), 0.0);
    float bez = max(min(GlassParams.y, hmin), 1.0);
    float k = 1.0 - clamp(fd / bez, 0.0, 1.0);

    vec2 g = n * 0.85 * k / sqrt(max(1.0 - k * k, 0.015));
    vec3 N = normalize(vec3(g, 1.0));
    vec3 d = normalize(vec3(p / (5.0 * max(b.x, b.y)), -1.0));

    float u = 1.0 - clamp(fd / hmin, 0.0, 1.0);
    float mag = 1.0 + 0.14 * clamp(GlassParams.z / (18.0 * guiScale), 0.0, 1.0);
    vec2 base = p * mix(1.0 / mag, 1.0, u * u);

    float depth = GlassParams.z;
    float gap = depth * 0.5;
    float disp = GlassParams.w;

    vec3 glass = vec3(0.0);
    float tir = 0.0;
    for (int ch = 0; ch < 3; ch++) {
        float ior = 1.5 + (float(ch) - 1.0) * disp * 0.12;
        vec3 r1 = refract(d, N, 1.0 / ior);
        vec2 pe = base + r1.xy * depth / max(-r1.z, 0.05);
        vec3 r2 = refract(r1, vec3(0.0, 0.0, 1.0), ior);
        if (dot(r2, r2) < 0.01) {
            r2 = normalize(vec3(r1.xy * 0.3, -1.0));
            tir += 1.0 / 3.0;
        }
        vec2 s = PanelRect.xy + pe + r2.xy * (-gap / min(r2.z, -0.05));
        vec3 sampled = sampleBg(s);
        if (ch == 0) glass.r = sampled.r;
        else if (ch == 1) glass.g = sampled.g;
        else glass.b = sampled.b;
    }

    glass *= 1.0 - 0.18 * k - 0.22 * tir;
    float tintAlpha = clamp(TintColor.a, 0.04, 0.88);
    glass = mix(glass, TintColor.rgb, tintAlpha * 0.72);

    float F = 0.04 + 0.96 * pow(1.0 - clamp(dot(-d, N), 0.0, 1.0), 5.0);
    vec3 env = envAt(reflect(d, N), gl_FragCoord.xy, guiScale);
    glass = mix(glass, env, max(F, pow(k, 3.0) * 0.45) * RimParams.x);

    vec3 iri = 0.5 + 0.5 * cos(6.2832 * (atan(n.y, n.x) / 6.2832 * 1.5 + vec3(0.0, 0.33, 0.67)));
    glass += iri * exp(-fd / (1.6 * guiScale)) * disp * 0.55;

    vec4 centerBg = texture(Sampler0, clamp(gl_FragCoord.xy / ScreenSize, vec2(0.001), vec2(0.999)));
    float outAlpha = centerBg.a > 0.01 ? 1.0 : clamp(tintAlpha + F * 0.45, tintAlpha, 0.92);
    fragColor = vec4(clamp(glass, 0.0, 1.0), aa * outAlpha * RimParams.z) * vertexColor;
}
