package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.world.phys.Vec3;

/**
 * The air that a fireball draws up after it as it climbs away, where no {@link MushroomCloud} can rise. It carries
 * dust from the crater's floor up and in towards the fireball, which makes the stem. The puffs of the stem share it, but
 * each still goes round what is in its way.
 */
final class Updraft {
    /** How fast it draws at the foot at first, next to how fast the top of the stem climbs. */
    private static final double DRAW = 1.8;
    /** How long it takes to ease off, in ticks, and what is left of it then. */
    private static final float EASING = 75.0F;
    private static final float LEAST = 0.1F;
    /** What strays further out than this, next to the stem's own width, as along the roof of a cave, isn't drawn in again. */
    private static final double HOLD = 1.5;
    private static final double DRAG = 0.72;

    private final double x;
    private final double z;
    private final double width;
    private final double rise;
    private final int lifetime;
    private double foot;
    private double top;
    /** How far the top climbs in this tick. */
    private double climb;
    private int age = 1;

    /**
     * @param top      how high the stem reaches at first
     * @param width    how wide the stem is, for {@link BlastEffects#stemReach}
     * @param climb    how fast the top climbs at first, still flung up by the blast
     * @param rise     how fast it then rises by itself
     * @param lifetime how long the stem lasts, in ticks
     */
    Updraft(double x, double z, double top, double width, double climb, double rise, int lifetime) {
        this.x = x;
        this.z = z;
        this.foot = top;
        this.top = top;
        this.width = width;
        this.climb = climb;
        this.rise = rise;
        this.lifetime = lifetime;
    }

    /** Lets it reach down to the crater's floor, once that is open. */
    void from(double floor) {
        this.foot = Math.min(floor, this.top);
    }

    double top() {
        return this.top;
    }

    /** How high in the stem this is, 0 at the foot to 1 at the top. */
    float high(double y) {
        return (float) Math.clamp((y - this.foot) / this.height(), 0.0, 1.0);
    }

    private double height() {
        return Math.max(this.top - this.foot, 0.5);
    }

    /** How strongly it still draws, from 1 down. */
    static float draft(int age) {
        return Math.max(1.0F - age / EASING, LEAST);
    }

    /**
     * Where it takes something in a tick. What is at the top climbs along with that, and never past it.
     *
     * @param age how long the stem has stood, in ticks, from 1 up
     */
    Vec3 carry(double px, double py, double pz, int age) {
        for (; this.age < age; this.age++) {
            this.top += this.climb;
            this.climb = PuffParticle.nextVerticalSpeed(this.climb, DRAG, this.rise, this.age, this.lifetime);
        }
        float high = this.high(py);
        double drawn = DRAW * this.rise * draft(age) * (1.0 - high * high);
        double dx = px - this.x;
        double dz = pz - this.z;
        double reach = BlastEffects.stemReach(high);
        double in = 0.0;
        if (Math.hypot(dx, dz) <= this.width * reach * HOLD) {
            // It keeps its place across the stem, which narrows on the way up.
            float next = (float) Math.min(high + drawn / this.height(), 1.0);
            in = BlastEffects.stemReach(next) / reach - 1.0;
        }
        return new Vec3(dx * in, high * this.climb + drawn, dz * in);
    }
}
