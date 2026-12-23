#version 330

uniform sampler2D Sampler0;

in vec2 texCoord0;
in vec4 vertexColor;
flat in vec3 artRect;

out vec4 fragColor;

float sdRoundedBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + vec2(r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

void main() {
    vec2 halfSize = max(artRect.yz, vec2(1.0));
    float radius = min(artRect.x, min(halfSize.x, halfSize.y));
    vec2 localPos = (texCoord0 - 0.5) * (halfSize * 2.0);

    float dist = sdRoundedBox(localPos, halfSize, radius);
    float aa = max(fwidth(dist), 0.75);
    float mask = 1.0 - smoothstep(-aa, aa, dist);
    if (mask <= 0.002) {
        discard;
    }

    vec4 tex = texture(Sampler0, texCoord0) * vertexColor;

    float borderBand = smoothstep(-1.5, -0.5, dist) * (1.0 - smoothstep(-0.5, 0.25, dist));
    float topLeftBias = clamp(0.65 - texCoord0.x * 0.35 - texCoord0.y * 0.45, 0.12, 0.65);
    vec3 finalRgb = mix(tex.rgb, vec3(1.0), borderBand * topLeftBias * 0.35);

    fragColor = vec4(finalRgb, tex.a * mask);
}
