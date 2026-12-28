package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * Dust of the ring a blast drives out along the ground. It starts low and thick over the crater as that opens, then races
 * outward and rolls as it goes: out along the ground, up in front and back over the top. It rolls only as fast as it
 * spreads, so its top lags behind but never rushes back in. It goes ever slower but never quite stops: it still creeps
 * outward as it frays, lower the wider it gets and further in some places than in others.
 * Past the crater it keeps to the ground, up and down.
 */
final class RingDust extends PuffParticle {
    /** How fast it rolls, next to a wheel that rolls along the ground. From 1 on, its top would move inward. */
    private static final double ROLLING = 0.8;
    /** How much of the dust trails behind the front instead of rolling in it, and covers the crater at first. */
    private static final float TRAILING = 0.3F;
    /** How far round the roll the next puff starts, in radians: the golden angle, so that they leave no gaps and the ring's edge is even. */
    private static final double APART = 2.39996;
    /** How high it is at first, next to its highest. */
    private static final double LOW = 0.4;
    /** How far it has gone when it is at its highest, next to half the width of its roll. */
    private static final double WELLED_UP = 2.5;
    /** How much further than the rest it gets where it pushes ahead, and how much less far where it lags. */
    private static final double UNEVEN = 0.11;
    /** How much more uneven its height is than how far it gets. It is highest where it pushes ahead. */
    private static final double BILLOWS = 2.5;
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
    /** How far it goes, next to the ring as a whole. */
    private final double pace;
    /** How high it goes, next to the ring as a whole. */
    private final double tall;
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
     * @param reach how far it goes from there in the time it takes to get down to about a third of its speed
     * @param slows how soon it slows down, in ticks: after this many it goes half as fast as at first
     * @param wide  half as wide as the roll is
     * @param high  half as high as it is at its highest
     * @param lobes where round the ring it pushes ahead, in radians: any angle, to make each ring its own
     */
    record Ring(Vec3 center, double ground, double rim, double start, double reach, double slows, double wide, double high, float growth, double lobes, int color) {
        /** How far it has gone by then. It goes on for ever, but ever slower. */
        double gone(int age) {
            return this.reach * Math.log1p(age / this.slows);
        }

        /** How far it gets in this direction, next to the ring as a whole. */
        double pace(double angle) {
            return 1.0 + UNEVEN * (0.6 * Math.sin(3.0 * angle + this.lobes) + 0.4 * Math.sin(7.0 * angle - 2.0 * this.lobes));
        }

        /** Half as high as it is by then: it wells up as it gets going, then thins out as it spreads. */
        double height(int age) {
            double gone = this.gone(age);
            double full = WELLED_UP * this.wide;
            return this.high * Mth.lerp(Math.min(gone / full, 1.0), LOW, 1.0) * Math.min((this.start + full) / (this.start + gone), 1.0);
        }

        /** How far it has turned by then, in radians. */
        double turned(double pace, int age) {
            return ROLLING * pace * this.gone(age) / this.wide;
        }

        /** How far from the blast a puff is. */
        double out(double pace, double deep, double place, int age) {
            return this.start + pace * this.gone(age) + this.wide * deep * Math.cos(place + this.turned(pace, age));
        }

        /** How high a puff is over the ground. */
        double up(double pace, double deep, double place, int age) {
            return this.height(age) * (1.0 + deep * Math.sin(place + this.turned(pace, age)));
        }
    }

    private RingDust(ClientLevel level, Ring shape, double outX, double outZ, double start, double pace, double tall, double deep, double place, int lifetime, float size) {
        super(level, shape.center.x + outX * start * shape.out(pace, deep, place, 0), shape.ground + 0.2 + tall * shape.up(pace, deep, place, 0),
            shape.center.z + outZ * start * shape.out(pace, deep, place, 0),
            0.0, 0.0, 0.0, lifetime, size * 0.9F, size * 1.95F, shape.growth, 0.87, 0.0, shape.color);
        this.shape = shape;
        this.outX = outX;
        this.outZ = outZ;
        this.pace = pace;
        this.tall = tall;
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
        double pace = shape.pace(angle);
        double tall = 1.0 + BILLOWS * (pace - 1.0);
        if (trails) {
            double behind = Mth.lerp(random.nextDouble(), 0.15, 0.85);
            return new RingDust(level, shape, Math.cos(angle), Math.sin(angle), behind, pace * behind, tall, 0.4, place, lifetime * 3 / 5, size);
        }
        return new RingDust(level, shape, Math.cos(angle), Math.sin(angle), 1.0, pace * Mth.lerp(random.nextDouble(), 0.86, 1.08), tall,
            Math.sqrt(Mth.lerp(random.nextDouble(), 0.35, 1.0)), place, lifetime, size);
    }

    @Override
    protected Vec3 carried(double x, double y, double z) {
        double out = this.shape.out(this.pace, this.deep, this.place, this.age) - this.shape.out(this.pace, this.deep, this.place, this.age - 1);
        double up = this.tall * (this.shape.up(this.pace, this.deep, this.place, this.age) - this.shape.up(this.pace, this.deep, this.place, this.age - 1));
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
        return this.shape == null ? 1.0F : 1.0F + SHADING * (float) (this.deep * Math.sin(this.place + this.shape.turned(this.pace, this.age)));
    }
}
