#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:dynamictransforms.glsl>
#include <explosions_reimagined:scorch.glsl>

// Works a mark's pixels out into finished colours, for shader packs: their programs only know plain textures.
uniform sampler2D Sampler0;

layout(location = 0) out vec4 fragColor;

void main() {
    vec4 pixel = texelFetch(Sampler0, ivec2(gl_FragCoord.xy), 0);
    #ifdef EMBERS
    fragColor = embers(pixel);
    #else
    // The pack lights it. Packs mix colours by their real brightness, where the same share of soot would look much thinner.
    fragColor = soot(pixel, 1.0);
    fragColor.a = 1.0 - pow(1.0 - fragColor.a, 1.8);
    #endif
}
