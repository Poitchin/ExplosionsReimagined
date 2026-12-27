package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * Dust of the ring a blast drives out along the ground. It starts low and thick over the crater as that opens, then races
 * outward and rolls as it goes: out along the ground, up in front and back over the top. It rolls only as fast as it
 * spreads, so its top lags behind but never rushes back in. As it slows down it sinks, and frays where it lies.
 * Past the crater it keeps to the ground, up and down.
 */
final class RingDust extends PuffParticle {
    /** How fast it rolls, next to a wheel that rolls along the ground. From 1 on, its top would move inward. */
    private static final double ROLLING = 0.8;
    /** How much of the dust trails behind the front instead of rolling in it, and covers the crater at first. */
    private static final float TRAILING = 0.3F;
    /** How far round the roll the next puff starts, in radians: the golden angle, so that they leave no gaps and the ring's edge is even. */
    private static final double APART = 2.39996;
    /** How high it is at first and once it has sunk, next to its highest. */
    private static final double LOW = 0.4;
    private static final double SUNK = 0.45;
    /** How much lighter it is on top of the roll, and darker underneath. */
    private static final float SHADING = 0.25F;
    /** The share of its life a puff stays whole. */
    private static final float WHOLE = 0.45F;

    /** The highest step in the ground it goes up, rather than being stopped by it. */
    private static final double STEP = 1.2;
    /** How fast it goes up a step and down one, in blocks a tick. */
    private static final double CLIMBS = 0.6;
    private static final double FALLS = 0.4;
    /** How far down it looks for the ground. */
    private static final double LOOKS = 6.0;

    private final Ring shape;
    private final double outX;
    private final double outZ;
    /** How far from the middle of the roll it is, 1 for its surface. */
    private final double deep;
    /** Where in the roll it started: 0 in front, a quarter turn on top. */
    private final double place;
    /** The height of the ground it is over. */
    private double ground;

    /**
     * The shape of a ring, in blocks.
     *
     * @param rim   how far from the blast the crater reaches at most: it goes straight over that
     * @param start how far from the blast the middle of its roll starts
     * @param reach how far it goes from there
     * @param wide  half as wide as the roll is
     * @param high  half as high as it is at its highest
     * @param drag  the share of its speed it keeps each tick
     */
    record Ring(Vec3 center, double ground, double rim, double start, double reach, double wide, double high, float growth, double drag, int color) {
        /** How much of its way it has gone by then, from 0 to 1. */
        double gone(int age) {
            return 1.0 - Math.pow(this.drag, age);
        }

        /** How far it has turned by then, in radians. */
        double turned(int age) {
            return ROLLING * this.reach * this.gone(age) / this.wide;
        }

        /** Half as high as it is by then: it wells up as it gets going and sinks as it comes to a stop. */
        double height(int age) {
            double sinking = Mth.smoothstep((float) Math.clamp((age * (1.0 - this.drag) - 1.2) / 3.0, 0.0, 1.0));
            return this.high * Mth.lerp(Math.min(this.gone(age) * 2.0, 1.0), LOW, 1.0) * Mth.lerp(sinking, 1.0, SUNK);
        }

        /** How far outward a puff is from the middle of the roll. */
        double out(double deep, double place, int age) {
            return this.wide * deep * Math.cos(place + this.turned(age));
        }

        /** How high a puff is over the ground. */
        double up(double deep, double place, int age) {
            return this.height(age) * (1.0 + deep * Math.sin(place + this.turned(age)));
        }
    }

    private RingDust(ClientLevel level, Ring shape, double outX, double outZ, double pace, double deep, double place, int lifetime, float size) {
        super(level, shape.center.x + outX * (shape.start * pace + shape.out(deep, place, 0)), shape.ground + 0.2 + shape.up(deep, place, 0),
            shape.center.z + outZ * (shape.start * pace + shape.out(deep, place, 0)),
            outX * shape.reach * (1.0 - shape.drag) * pace, 0.0, outZ * shape.reach * (1.0 - shape.drag) * pace,
            lifetime, size * 0.9F, size * 1.95F, shape.growth, shape.drag, 0.0, shape.color);
        this.shape = shape;
        this.outX = outX;
        this.outZ = outZ;
        this.deep = deep;
        this.place = place;
        this.ground = shape.ground;
    }

    /**
     * @param i        which one of the ring's it is, of {@code all}
     * @param lifetime how long it lasts
     */
    static RingDust of(ClientLevel level, Ring shape, int i, int all, int lifetime, float size, RandomSource random) {
        // The front and what trails behind it each go all the way round, so that neither has gaps.
        int front = Math.max(Math.round(all * (1.0F - TRAILING)), 1);
        boolean trails = i >= front;
        double angle = Math.TAU * (trails ? (i - front + random.nextDouble()) / (all - front) : (i + random.nextDouble()) / front);
        double place = i * APART + random.nextDouble() * 0.5;
        if (trails) {
            return new RingDust(level, shape, Math.cos(angle), Math.sin(angle), Mth.lerp(random.nextDouble(), 0.15, 0.85), 0.4, place, lifetime * 3 / 5, size);
        }
        return new RingDust(level, shape, Math.cos(angle), Math.sin(angle), Mth.lerp(random.nextDouble(), 0.97, 1.03),
            Math.sqrt(Mth.lerp(random.nextDouble(), 0.35, 1.0)), place, lifetime, size);
    }

    @Override
    protected Vec3 carried(double x, double y, double z) {
        double out = this.shape.out(this.deep, this.place, this.age) - this.shape.out(this.deep, this.place, this.age - 1);
        double up = this.shape.up(this.deep, this.place, this.age) - this.shape.up(this.deep, this.place, this.age - 1);
        return new Vec3(this.outX * out, up + this.followed(x, z), this.outZ * out);
    }

    /** How far up or down it goes to keep to the ground. */
    private double followed(double x, double z) {
        if (Math.hypot(x - this.shape.center.x, z - this.shape.center.z) < this.shape.rim) {
            return 0.0;
        }
        double from = this.ground + STEP;
        double lowest = this.ground - LOOKS;
        double under = Solids.floor(this.level, x, from, z, lowest);
        // What it is about to go over, so that it is up there in time.
        double ahead = Solids.floor(this.level, x + this.outX, from, z + this.outZ, lowest);
        double to = Math.max(under > from ? this.ground : under, ahead > from ? lowest : ahead);
        double step = Math.clamp(to - this.ground, -FALLS, CLIMBS);
        this.ground += step;
        return step;
    }

    @Override
    protected int smokeFrame(float worn) {
        return Math.clamp((int) ((worn - WHOLE) / (1.0F - WHOLE) * Sprites.FRAMES), 0, Sprites.FRAMES - 1);
    }

    @Override
    protected float shadeScale() {
        // The first look is taken before it has a shape.
        return this.shape == null ? 1.0F : 1.0F + SHADING * (float) (this.deep * Math.sin(this.place + this.shape.turned(this.age)));
    }
}
