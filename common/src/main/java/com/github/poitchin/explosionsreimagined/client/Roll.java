package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * The slow roll of a fireball: up through the middle, out over the top, down the outside and in again underneath. It is
 * slight and brief below {@link Chain#BIG}, and strong and long-lived on a bigger blast that can't raise a {@link MushroomCloud}. Its
 * puffs still fly by themselves. They share this, which finds the ring they turn about from where they all are, so it
 * climbs and widens as they do. The bigger the blast, the more its smoke also swells and churns in itself, so that it
 * never hangs in the air as one solid lump.
 */
final class Roll {
    /** The blast has let go of its puffs by then, in ticks. */
    private static final int AFTER = 5;
    private static final float RAMP = 10.0F;
    /** With fewer left than this there is no telling where the middle is. */
    private static final int FEWEST = 6;
    /** How strongly an ordinary blast rolls at most, next to a mushroom cloud. */
    private static final float SLIGHT = 0.2F;

    /** How far from the ring a puff may be, in the ring's radius, and how firmly it is drawn back from further off. */
    private static final double REACH = 0.9;
    private static final double GATHER = 2.0;

    /** How much a lively fireball still swells in a tick at first, as a share of its size, and how long that takes to ease off. */
    private static final double SWELL = 0.007;
    private static final double SWELLS_FOR = 40.0;
    /** How much of a mushroom cloud's staying power its roll has, so that the smoke still rolls once the fire is out. */
    private static final float KEEPS_ROLLING = 0.7F;
    /** How fast its smoke churns at most, in fireball radii a tick, how long that takes to ease off, and what is left of it. */
    private static final double CHURN = 0.022;
    private static final double CHURNS_FOR = 60.0;
    private static final double CHURN_LEFT = 0.25;
    /** The liveliest smoke churns no more than this, or it would tear apart. */
    private static final double CHURNS_WHOLE = 0.7;

    private final double x;
    private final double z;
    private final float strength;
    private final float bloom;
    private final float lively;
    private final double size;
    /** Where the eddies in it lie: no two fireballs churn alike. */
    private final double[] eddies;
    private int age;
    private int seen;
    private double sumOut;
    private double sumY;
    /** The ring, from where the puffs were a tick ago. Its radius is 0 while it isn't known. */
    private double ring;
    private double height;

    /**
     * @param lively see {@link BlastEffects#lively}
     * @param size   the radius of the fireball
     */
    Roll(Vec3 center, float strength, float bloom, float lively, double size, RandomSource random) {
        this.x = center.x;
        this.z = center.z;
        this.strength = strength;
        this.bloom = bloom;
        this.lively = lively;
        this.size = size;
        this.eddies = new double[] {random.nextDouble() * Math.TAU, random.nextDouble() * Math.TAU, random.nextDouble() * Math.TAU};
    }

    /**
     * How strongly a blast rolls, next to a mushroom cloud: barely a hint on tiny blasts, gentle on TNT, more just
     * below a mushroom cloud, strong with a {@link BlastEffects#bloom}, and weaker high in the air.
     *
     * @param free how much of its fireball is free to, 0..1: what is under water or rushes along a tunnel isn't
     */
    static float strength(float radius, float bloom, float free, float nearGround) {
        float slight = Mth.lerp(Math.clamp((radius - 1.0F) / 7.0F, 0.0F, 1.0F), 0.05F, SLIGHT) + 0.04F * Math.clamp(radius - 8.0F, 0.0F, 4.0F);
        return Math.max(slight * free * Mth.lerp(nearGround, 0.4F, 1.0F), bloom * bloom * Mth.lerp(nearGround, 0.55F, 1.0F));
    }

    /** How much of the push that spreads the top of a fireball is left to it: the roll carries the top outward by itself. */
    static float spreading(float strength) {
        return 1.0F - 0.8F * strength;
    }

    /**
     * How far it turns in a tick, in radians. Small blasts lose coherence sooner so their smoke breaks up naturally.
     *
     * @param lasting how long it goes on, 0..1: 1 as long as a mushroom cloud
     */
    static float turn(int age, float strength, float lasting) {
        float ramp = Math.clamp((age - AFTER) / RAMP, 0.0F, 1.0F);
        float rate = Mth.lerp(lasting, 0.002F, 0.012F) + 0.10F * (float) Math.exp(-age / Mth.lerp(lasting, 22.0, 70.0));
        return strength * ramp * Math.min(rate, MushroomCloud.rolling(age));
    }

    /**
     * Where the roll takes a puff in a tick. All puffs of the blast are born together, so their age tells one tick from the next.
     *
     * @return how far along x, y and z
     */
    Vec3 carry(double px, double py, double pz, int age) {
        if (age != this.age) {
            this.age = age;
            this.ring = this.seen >= FEWEST ? this.sumOut / this.seen : 0.0;
            this.height = this.seen >= FEWEST ? this.sumY / this.seen : 0.0;
            this.seen = 0;
            this.sumOut = 0.0;
            this.sumY = 0.0;
        }
        double dx = px - this.x;
        double dz = pz - this.z;
        double out = Math.hypot(dx, dz);
        this.seen++;
        this.sumOut += out;
        this.sumY += py;
        float turn = turn(age, this.strength, Math.max(this.bloom, KEEPS_ROLLING * this.lively));
        if (this.ring <= 0.0 || turn <= 0.0F) {
            return Vec3.ZERO;
        }
        double[] way = around(out, py - this.height, this.ring, turn, Mth.lerp(this.bloom, 0.65, GATHER));
        double flat = out > 1.0E-3 ? way[0] / out : 0.0;
        double up = py - this.height;
        double ramp = Math.clamp((age - AFTER) / RAMP, 0.0F, 1.0F);
        double swell = SWELL * ramp * this.lively * Math.exp(-age / SWELLS_FOR);
        double churn = CHURN * this.size * ramp * Math.min(this.lively, CHURNS_WHOLE) * (CHURN_LEFT + (1.0 - CHURN_LEFT) * Math.exp(-age / CHURNS_FOR));
        return new Vec3(dx * (flat + swell), way[1] + up * swell, dz * (flat + swell)).add(churned(dx / this.size, up / this.size, dz / this.size, age, this.eddies).scale(churn));
    }

    /**
     * Which way the eddies in a fireball take something: by about 1 at most, give or take. They only stir it: nowhere do they pile smoke
     * up or leave a hole, and what is close together stays so.
     *
     * @param x how far it is from the middle, in fireball radii, and y and z the same
     */
    static Vec3 churned(double x, double y, double z, double age, double[] eddies) {
        double a = eddies[0] + age * 0.034;
        double b = eddies[1] - age * 0.028;
        double c = eddies[2] + age * 0.023;
        double k = 6.5;
        return new Vec3(Math.sin(k * z + a) + Math.cos(k * y + b), Math.sin(k * x + b) + Math.cos(k * z + c), Math.sin(k * y + c) + Math.cos(k * x + a))
            .scale(0.41);
    }

    /**
     * How far outward and up something moves as the ring turns.
     *
     * @param out  how far it is from the axis
     * @param up   how far above the ring
     * @param ring the ring's radius
     */
    static double[] around(double out, double up, double ring, double turn) {
        return around(out, up, ring, turn, GATHER);
    }

    static double[] around(double out, double up, double ring, double turn, double gather) {
        double in = out - ring;
        // What strays from the ring is drawn back to it, or the turn would fling it off in clumps.
        double far = Math.hypot(in, up);
        double stray = far - ring * REACH;
        double pull = stray > 0.0 ? Math.min(turn * gather * stray / far, 0.5) : 0.0;
        // Slower outward the nearer the axis, or the top would part in the middle, and never past it from underneath.
        double sideways = (up * turn - in * pull) * Math.min(out / ring, 1.0);
        return new double[] {Math.max(sideways, -out * 0.5), -in * turn - up * pull};
    }
}
