#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

// Soot and embers, from vertices and pixels that stay on the graphics card (see ScorchRenderer). What changes from frame to
// frame comes in through DynamicTransforms:
//   ModelOffset     where the mark is, seen from the camera
//   ColorModulator  the soot's colour, and how much of it is left
//   TextureMat[0]   the embers' colour and strength
//   TextureMat[1]   the mark's age, how long its embers last, in ticks, and how many tiles its texture has across and down
layout(location = 0) in vec3 Position;
// In tiles
layout(location = 1) in vec2 UV0;
// How light it is there
layout(location = 2) in vec4 Color;

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out float light;
layout(location = 3) out vec2 texCoord0;

void main() {
    vec3 seen = Position + ModelOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(seen, 1.0);

    sphericalVertexDistance = fog_spherical_distance(seen);
    cylindricalVertexDistance = fog_cylindrical_distance(seen);
    light = Color.r;
    texCoord0 = UV0 / TextureMat[1].zw;
}
