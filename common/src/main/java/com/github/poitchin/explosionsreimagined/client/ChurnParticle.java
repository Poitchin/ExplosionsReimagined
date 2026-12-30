package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Water churned white by a blast under it. Its gas swells, is pressed back in on itself by the water round it, and comes
 * apart as it springs back, some of it further than the rest, before it rises; at the surface it spreads out along it.
 */
final class ChurnParticle extends PuffParticle {
    /** When the water starts to press the gas back in, when it is at its smallest, and when it has sprung back, in ticks. */
    private static final float COLLAPSE = 4.0F;
    static final int CLOSED = 11;
    private static final float SPRUNG = 28.0F;
    /** How much of its first width it has at its smallest, and the least and most of it after that. */
    private static final float SMALLEST = 0.35F;
    static final float LEAST = 0.4F;
    static final float MOST = 0.75F;

    /** Light it is seen by: some its own, as foam is bright even where the water round it is dark. */
    private static final int GLOW = 9;
    /** The middle of the blast, which it is drawn back to. */
    private final Vec3 middle;
    /** How strongly the gas cavity pulses, 0..1: deep blasts oscillate, shallow ones vent straight out. */
    private final float pulseStrength;
    /** How far out this bit of it springs back. All of it alike would beat like a heart. */
    private final float again;

    ChurnParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, int lifetime, float startSize, float endSize, float growth,
        double drag, double lift, int color, Vec3 middle, float pulseStrength) {
        super(level, x, y, z, xd, yd, zd, lifetime, startSize, endSize, growth, drag, lift, color);
        this.middle = middle;
        this.pulseStrength = pulseStrength;
        this.again = Mth.lerp(this.random.nextFloat(), LEAST, MOST);
        this.inWater();
    }

    @Override
    protected int getLightCoords(float partialTick) {
        int light = super.getLightCoords(partialTick);
        return LightCoordsUtil.pack(Math.max(LightCoordsUtil.block(light), GLOW), LightCoordsUtil.sky(light));
    }

    /** In with the rest of the gas as that closes, and out again with it. */
    @Override
    protected Vec3 carried(double x, double y, double z) {
        double by = pulse(this.age, this.pulseStrength, this.again) / pulse(this.age - 1.0F, this.pulseStrength, this.again) - 1.0;
        return by == 0.0 ? Vec3.ZERO : new Vec3(x, y, z).subtract(this.middle).scale(by);
    }

    /** Packed together its puffs get smaller too, though not by as much, and stay so. */
    @Override
    public float getQuadSize(float partialTick) {
        return super.getQuadSize(partialTick) * (0.5F + 0.5F * pulse(Math.min(this.age + partialTick, CLOSED), this.pulseStrength, this.again));
    }

    /** How wide the gas is next to how wide it would be if nothing pressed on it: in faster and faster, then part of the way out again. */
    static float pulse(float age, float strength, float again) {
        if (strength <= 0.0F || age <= COLLAPSE) {
            return 1.0F;
        }
        float wide;
        if (age < CLOSED) {
            float through = (age - COLLAPSE) / (CLOSED - COLLAPSE);
            wide = Mth.lerp(through * through, 1.0F, SMALLEST);
        } else {
            wide = Mth.lerp(Mth.sin(Math.min((age - CLOSED) / (SPRUNG - CLOSED), 1.0F) * Mth.HALF_PI), SMALLEST, again);
        }
        return Mth.lerp(strength, 1.0F, wide);
    }
}
