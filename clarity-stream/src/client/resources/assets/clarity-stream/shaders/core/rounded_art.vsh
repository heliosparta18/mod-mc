#version 330

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;

out vec2 texCoord0;
out vec4 vertexColor;
flat out vec3 artRect;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    texCoord0 = UV0;
    vertexColor = Color * ColorModulator;
    float radius = float(UV2.x) * 0.01;
    float halfW = float((UV2.y >> 12) & 0xFFF) * 0.5;
    float halfH = float(UV2.y & 0xFFF) * 0.5;
    artRect = vec3(radius, halfW, halfH);
}
