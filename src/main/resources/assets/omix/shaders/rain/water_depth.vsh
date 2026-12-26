#version 330 core

layout(location = 0) in ivec4 span;
uniform mat4 uViewProjection;
uniform vec3 uOrigin;

void main() {
    float x = float((gl_VertexID & 1) == 0 ? span.x : span.y);
    float z = float(span.w + (gl_VertexID >> 1));
    vec3 position = uOrigin + vec3(x, float(span.z), z);
    position.y += 8.0 / 9.0;
    gl_Position = uViewProjection * vec4(position, 1.0);
}
