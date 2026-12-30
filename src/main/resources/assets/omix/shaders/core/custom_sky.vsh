#version 330

#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

out vec3 skyRay;

void main() {
    // Reconstruct a world-space direction at each corner of a fullscreen triangle.
    vec2 corner = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2) * 2.0 - 1.0;
    gl_Position = vec4(corner, 1.0, 1.0);
    vec4 view = inverse(ProjMat) * gl_Position;
    skyRay = view.xyz * mat3(ModelViewMat);
}
