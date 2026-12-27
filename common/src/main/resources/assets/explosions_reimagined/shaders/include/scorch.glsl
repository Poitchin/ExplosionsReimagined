// The colours of soot and embers, by a pixel that says how much soot, how hot, when it flickers, and which shade of soot.
// Needs DynamicTransforms, filled in as scorch.vsh says.

// Flat shades only, as if drawn by hand. Wearing off lowers all of it, so a mark goes pixel by pixel, from its rim inwards.
vec4 soot(vec4 pixel, float light) {
    float amount = pixel.r - (1.0 - ColorModulator.a);
    float alpha = amount > 0.58 ? 0.88 : amount > 0.38 ? 0.68 : amount > 0.22 ? 0.42 : 0.0;
    float shade = pixel.a > 0.66 ? 2.3 : pixel.a > 0.40 ? 1.6 : 1.0;
    return vec4(ColorModulator.rgb * shade * light, alpha);
}

// From hot to cold in four flat colours, each pixel in its own time, and flickering in steps like the game's magma.
vec4 embers(vec4 pixel) {
    vec4 look = TextureMat[0];
    float age = TextureMat[1].x;
    if (pixel.g <= 0.0 || look.a <= 0.0) {
        return vec4(0.0);
    }
    float flicker = 0.07 * sin(floor(age / 5.0) * 0.9 + pixel.b * 6.2832);
    float heat = pixel.g * min(look.a, 1.0) + flicker - age / TextureMat[1].y * 0.95;
    if (heat < 0.06) {
        return vec4(0.0);
    }
    vec3 color = heat > 0.62 ? mix(look.rgb, vec3(1.0, 0.95, 0.72), 0.55)
        : heat > 0.40 ? look.rgb
        : heat > 0.20 ? pow(look.rgb, vec3(1.6)) * 0.76
        : pow(look.rgb, vec3(2.4)) * 0.42;
    return vec4(color, 1.0);
}
