package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;

/**
 * Water churned white by a blast under it. Its gas swells, falls back in on itself and swells again, smaller, before it
 * rises; at the surface it spreads out along it.
 */
final class ChurnParticle extends PuffParticle {
    /** When the gas falls back in, in ticks, and how long that takes. */
    private static final float COLLAPSE = 4.0F;
    private static final float COLLAPSE_TICKS = 7.0F;

    /** Light it is seen by: some its own, as foam is bright even where the water round it is dark. */
    private static final int GLOW = 9;
    /** How strongly the gas cavity pulses, 0..1: deep blasts oscillate, shallow ones vent straight out. */
    private final float pulseStrength;

    ChurnParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, int lifetime, float startSize, float endSize, float growth,
        double drag, double lift, int color, float pulseStrength) {
        super(level, x, y, z, xd, yd, zd, lifetime, startSize, endSize, growth, drag, lift, color);
        this.pulseStrength = pulseStrength;
        this.inWater();
    }

    @Override
    protected int getLightCoords(float partialTick) {
        int light = super.getLightCoords(partialTick);
        return LightCoordsUtil.pack(Math.max(LightCoordsUtil.block(light), GLOW), LightCoordsUtil.sky(light));
    }

    @Override
    public float getQuadSize(float partialTick) {
        return super.getQuadSize(partialTick) * pulse(this.age + partialTick, this.pulseStrength);
    }

    /** 1, dipping once as a deep gas cavity falls back in. */
    static float pulse(float age, float strength) {
        if (strength <= 0.0F) {
            return 1.0F;
        }
        float through = (age - COLLAPSE) / COLLAPSE_TICKS;
        return through <= 0.0F || through >= 1.0F ? 1.0F : 1.0F - 0.24F * strength * Mth.sin(through * Mth.PI);
    }
}
