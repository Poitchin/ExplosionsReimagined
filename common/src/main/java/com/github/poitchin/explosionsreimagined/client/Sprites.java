package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;

/**
 * The mod's particle sprites, looked up by name in the particle atlas,
 * which takes in every namespace's {@code textures/particle}. A missing one falls back to the usual one.
 */
final class Sprites {
    static final int VARIANTS = 4;
    static final int FRAMES = 8;

    /**
     * The fire of one kind of blast.
     *
     * @param frames by variant and frame
     * @param glow   the colour it leaves on its smoke for a moment
     */
    record Flames(Identifier[][] frames, int glow) {
    }

    static final Flames USUAL = new Flames(frames(BlastProfile.Fire.USUAL.sprites()), BlastProfile.Fire.USUAL.glow());
    private static final Identifier[][] PUFF = frames(ExplosionsReimagined.id("puff"));
    private static final Identifier[][] FOAM = frames(ExplosionsReimagined.id("foam"));
    private static final Identifier[][] SPRAY = frames(ExplosionsReimagined.id("spray"));
    private static final Map<BlastProfile.Fire, Flames> FLAMES = new HashMap<>();

    private Sprites() {
    }

    private static Identifier[][] frames(Identifier name) {
        Identifier[][] ids = new Identifier[VARIANTS][FRAMES];
        for (int v = 0; v < VARIANTS; v++) {
            for (int f = 0; f < FRAMES; f++) {
                ids[v][f] = name.withSuffix("_" + v + "_" + f);
            }
        }
        return ids;
    }

    static Flames flames(BlastProfile.Fire fire) {
        return FLAMES.computeIfAbsent(fire, f -> new Flames(frames(f.sprites()), f.glow()));
    }

    /** The profiles were reloaded. */
    static void forget() {
        FLAMES.clear();
    }

    static TextureAtlasSprite fire(Flames flames, int variant, int frame) {
        int f = Math.clamp(frame, 0, FRAMES - 1);
        return get(flames.frames[variant][f], USUAL.frames[variant][f]);
    }

    static TextureAtlasSprite puff(int variant, int frame) {
        int f = Math.clamp(frame, 0, FRAMES - 1);
        return get(PUFF[variant][f], Identifier.withDefaultNamespace("big_smoke_" + (4 + f)));
    }

    static TextureAtlasSprite foam(int variant, int frame) {
        int f = Math.clamp(frame, 0, FRAMES - 1);
        return get(FOAM[variant][f], PUFF[variant][f]);
    }

    static TextureAtlasSprite spray(int variant, int frame) {
        int f = Math.clamp(frame, 0, FRAMES - 1);
        return get(SPRAY[variant][f], PUFF[variant][f]);
    }

    static TextureAtlasSprite ember(Identifier sprite) {
        return get(sprite, BlastProfile.Embers.USUAL.sprite());
    }

    private static TextureAtlasSprite get(Identifier id, Identifier instead) {
        TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES);
        TextureAtlasSprite sprite = atlas.getSprite(id);
        return sprite == atlas.missingSprite() ? atlas.getSprite(instead) : sprite;
    }
}
