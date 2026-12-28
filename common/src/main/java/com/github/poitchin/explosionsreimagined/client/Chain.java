package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Explosions setting each other off, taken as one event that grows. Every blast adds its energy; each time the whole has
 * become half as big again it surges, with a flash, a wave and a thump of that size. Once it is big enough, and under
 * open sky, it raises a {@link MushroomCloud}. One very big explosion does so by itself.
 */
final class Chain {
    /** The size, in an explosion's power, at which it becomes more than the sum of its blasts: 27 TNT, or one blast of power 12. */
    static final float BIG = 12.0F;
    /** However big it gets, it looks and sounds no bigger than this. */
    static final float MAX_SIZE = 48.0F;
    /** From here on the wave and the rumble of a single blast grow towards those of a {@link #BIG} one, so they don't jump there. */
    private static final float NEAR_BIG = 8.0F;
    private static final float SURGE_STEP = 1.5F;
    /** It is over after this long without a blast, in ticks. */
    private static final int QUIET = 40;
    /**
     * TNT set off by other TNT follows within this, in ticks. Blasts further apart, as from a machine, fade from memory:
     * else after enough of them a single TNT would go off as if it were dozens.
     */
    private static final int GAP = 15;
    private static final double FADE = 0.98;
    private static final double REACH = 40.0;
    private static final int MAX_CHAINS = 4;

    private static final List<Chain> CHAINS = new ArrayList<>();
    /** Stands in for the chain of a blast that isn't in any. Nothing is ever added to it. */
    private static final Chain NONE = new Chain(Vec3.ZERO, BlastProfile.USUAL, Double.NaN);

    private final BlastProfile profile;
    private Vec3 center;
    private double energy;
    private int count;
    private int age;
    private float maxRadius;
    private double minX;
    private double maxX;
    private double minY;
    private double maxY;
    private double minZ;
    private double maxZ;
    private boolean silent = true;
    /** The middle of those of its blasts that went off under open sky, or broke through to it, or null if none did. */
    private @Nullable Vec3 openCenter;
    private double openEnergy;
    private float nextSurge = BIG;
    private int quiet;
    private @Nullable MushroomCloud cloud;
    private @Nullable WaterColumn column;
    /** The water it is going off in, if any: that of the first blast in it that had some. */
    private @Nullable Water water;
    /** The ground under the first blast, captured before the crater opens underneath it. */
    private @Nullable Ground ground;
    /** The height of the land or water under the first blast, looked up over an area fit for something {@link #BIG}. */
    private final double floor;
    /** Set while this chain's surge is on the current tick, so the triggering blast doesn't double up its effects. */
    private boolean surged;
    private boolean surgedAudio;
    private boolean surgedOpen;
    private boolean surgedWet;
    private boolean surgedScorch;
    private boolean surgedBurstCloud;

    private Chain(Vec3 center, BlastProfile profile, double floor) {
        this.center = center;
        this.floor = floor;
        this.profile = profile;
        this.minX = this.maxX = center.x;
        this.minY = this.maxY = center.y;
        this.minZ = this.maxZ = center.z;
    }

    static void clear() {
        CHAINS.clear();
        MushroomCloud.clear();
        WaterColumn.clear();
    }

    /** Goes by volume, as in {@link Boom#merge}. */
    private static double energy(float radius) {
        return Math.pow(radius, 3.0);
    }

    /** The power of one explosion with the energy of all so far. */
    float size() {
        return (float) Math.cbrt(this.energy);
    }

    private void add(Boom boom) {
        double more = energy(boom.radius());
        this.energy += more;
        this.count++;
        this.maxRadius = Math.max(this.maxRadius, boom.radius());
        this.minX = Math.min(this.minX, boom.center().x);
        this.maxX = Math.max(this.maxX, boom.center().x);
        this.minY = Math.min(this.minY, boom.center().y);
        this.maxY = Math.max(this.maxY, boom.center().y);
        this.minZ = Math.min(this.minZ, boom.center().z);
        this.maxZ = Math.max(this.maxZ, boom.center().z);
        this.center = this.center.lerp(boom.center(), more / this.energy);
        this.silent &= boom.silent();
        if (boom.open()) {
            this.openEnergy += more;
            this.openCenter = this.openCenter == null ? boom.center() : this.openCenter.lerp(boom.center(), more / this.openEnergy);
        }
        this.quiet = 0;
        if (boom.water() != null && (this.water == null || boom.water().under() > this.water.under())) {
            this.water = boom.water();
        }
        if (this.ground == null && boom.ground() != null) {
            this.ground = boom.ground();
        }
    }

    /** Whether a blast's water is deep enough to treat the chain as underwater rather than open-air. */
    static boolean isSubmerged(@Nullable Water water) {
        return isSubmerged(Water.wet(water));
    }

    /** As {@link #isSubmerged(Water)}, by how much of the blast is under water, 0..1. */
    static boolean isSubmerged(float wet) {
        return wet > 0.5F;
    }

    /**
     * Whether a new blast should join an existing chain rather than start its own. Blasts already big enough to surge on
     * their own only merge with blasts on the same tick whose fireballs overlap, so consecutive high-power blasts each get
     * their own surge, cloud, and sound. Dry and submerged blasts never share a chain.
     */
    static boolean joins(Vec3 chainCenter, float chainSize, int chainQuiet, boolean chainWet, Vec3 boomCenter, float boomRadius, boolean boomWet) {
        if (chainWet != boomWet) {
            return false;
        }
        if (boomRadius >= BIG) {
            if (chainQuiet > 0) {
                return false;
            }
            double overlap = (boomRadius + chainSize) * 0.75;
            return chainCenter.distanceToSqr(boomCenter) < overlap * overlap;
        }
        double reach = REACH + chainSize;
        return chainCenter.distanceToSqr(boomCenter) < reach * reach;
    }

    /**
     * Whether a surging chain represents an instantaneous concentrated detonation (one big blast or a tight same-tick
     * stack) whose mushroom cloud cap should act as the initial fireball itself, rather than rising gradually out of a
     * drawn-out or scattered TNT chain.
     */
    static boolean isBurst(int age, float maxRadius, float size, double span) {
        return age == 0 && (maxRadius >= BIG || span <= size * 0.5);
    }

    /** Takes in the blasts of this tick, before they are merged. */
    static void feed(Minecraft minecraft, ClientLevel level, List<Boom> booms) {
        for (Boom boom : booms) {
            Chain chain = nearest(boom.center(), boom.radius(), isSubmerged(boom.water()));
            if (chain == null) {
                if (CHAINS.size() >= MAX_CHAINS) {
                    Chain oldest = quietest();
                    if (oldest == null || (oldest.quiet == 0 && boom.radius() < BIG)) {
                        continue;
                    }
                    CHAINS.remove(oldest);
                }
                // The crater may be there by now, but wasn't yet when the blast itself looked, if less far down.
                double floor = Math.max(boom.floor(), Ground.floor(level, boom.center(), Math.max(boom.radius(), BIG)));
                chain = new Chain(boom.center(), boom.profile(), floor);
                CHAINS.add(chain);
            }
            chain.add(boom);
        }
        for (Chain chain : CHAINS) {
            if (chain.quiet == 0 && chain.size() >= chain.nextSurge) {
                chain.surge(minecraft, level);
            }
        }
    }

    /** The nearest chain that a blast here of this power {@link #joins}. */
    private static @Nullable Chain nearest(Vec3 center, float radius, boolean submerged) {
        Chain nearest = null;
        double best = Double.MAX_VALUE;
        for (Chain chain : CHAINS) {
            if (!joins(chain.center, chain.size(), chain.quiet, isSubmerged(chain.water), center, radius, submerged)) {
                continue;
            }
            double dist = chain.center.distanceToSqr(center);
            if (nearest == null || dist < best || (dist == best && chain.quiet <= nearest.quiet)) {
                nearest = chain;
                best = dist;
            }
        }
        return nearest;
    }

    private static @Nullable Chain quietest() {
        Chain picked = null;
        for (Chain chain : CHAINS) {
            if (picked == null || chain.quiet > picked.quiet || (chain.quiet == picked.quiet && chain.energy < picked.energy)) {
                picked = chain;
            }
        }
        return picked;
    }

    /** The one longest without a blast, or the first of them: what makes way when there are too many. */
    static <T> T quietest(List<T> things, ToIntFunction<T> quiet) {
        T picked = things.getFirst();
        for (T thing : things) {
            if (quiet.applyAsInt(thing) > quiet.applyAsInt(picked)) {
                picked = thing;
            }
        }
        return picked;
    }

    /** The chain a blast here is part of. One that isn't in any, as there are too many, gets an empty one. */
    static Chain at(Vec3 center, boolean submerged) {
        Chain chain = nearest(center, 0.0F, submerged);
        return chain == null ? NONE : chain;
    }

    /** How close a single blast of this power comes to a {@link #BIG} one, 0..1. */
    static float nearBig(float radius) {
        return Math.clamp((radius - NEAR_BIG) / (BIG - NEAR_BIG), 0.0F, 1.0F);
    }

    /** As {@link #nearBig(float)}, for a blast in this chain: 0 in the middle of something big, which has its own flash, wave and rumble. */
    float nearBigIn(float radius) {
        return this.dwarfs(radius) ? 0.0F : nearBig(radius);
    }

    /** Whether a blast of this power, which is in it, hardly counts next to the rest of it. */
    boolean dwarfs(float radius) {
        return dwarfs(this.size(), radius);
    }

    /** As {@link #dwarfs(float)}, for a chain of this size: whether it would be {@link #BIG} without the blast, too. */
    static boolean dwarfs(float size, float radius) {
        return energy(size) - energy(radius) >= energy(BIG);
    }

    /** Whether it surged on this tick, so its flash, shockwave and ground dust are out. */
    boolean surged() {
        return this.surged;
    }

    /** Whether the sound of its surge was scheduled on this tick. */
    boolean surgedAudio() {
        return this.surgedAudio;
    }

    /** Whether a surge in the open air threw up its ring of ground dust on this tick. */
    boolean surgedOpen() {
        return this.surgedOpen;
    }

    /** Whether a surge under water scheduled the effects on its surface on this tick. */
    boolean surgedWet() {
        return this.surgedWet;
    }

    /** Whether a multi-blast surge already counted this chain's scorch volume on this tick. */
    boolean surgedScorch() {
        return this.surgedScorch;
    }

    /** Whether a mushroom cloud is rising over it. */
    boolean hasCloud() {
        return this.cloud != null;
    }

    /** Whether its mushroom cloud was born on this tick and acts as the fireball of a blast of this power. */
    boolean ownsFireball(float radius) {
        return radius >= BIG && this.surgedBurstCloud;
    }

    static void tick() {
        for (Iterator<Chain> it = CHAINS.iterator(); it.hasNext(); ) {
            Chain chain = it.next();
            chain.surged = false;
            chain.surgedAudio = false;
            chain.surgedOpen = false;
            chain.surgedWet = false;
            chain.surgedScorch = false;
            chain.surgedBurstCloud = false;
            chain.age++;
            if (chain.cloud != null) {
                chain.cloud.feed(chain.size(), chain.quiet);
                if (chain.cloud.isFinished()) {
                    // Blasts smoke for themselves again, and the next surge raises a new one.
                    chain.cloud = null;
                }
            }
            if (chain.column != null) {
                chain.column.feed(chain.size(), chain.quiet, chain.silent);
                if (chain.column.isFinished()) {
                    chain.column = null;
                }
            }
            if (++chain.quiet > GAP && chain.nextSurge == BIG) {
                chain.energy *= FADE;
                chain.openEnergy *= FADE;
            }
            if (chain.quiet > QUIET) {
                it.remove();
            }
        }
    }

    private void surge(Minecraft minecraft, ClientLevel level) {
        float size = this.size();
        this.nextSurge = size * SURGE_STEP;
        // Under water it throws up water instead of a cloud.
        Water water = isSubmerged(this.water) ? this.water : null;
        // By now there may be a crater under it, or it has grown enough to reach ground that the first blast didn't.
        double floor = Math.max(this.floor, Ground.floor(level, this.center, size));
        // All at once may break a roof that each of them alone doesn't. Else the cloud belongs over those that were in the open.
        Vec3 rising = water != null ? null : Openness.toSky(level, this.center, this.maxRadius, size) ? this.center : this.openCenter;
        this.surged = true;
        this.surgedOpen = rising != null;
        this.surgedWet = water != null;
        this.surgedScorch = water == null && this.count > 1;
        // Sustained underwater chains raise a WaterColumn that keeps climbing while blasts continue;
        // single big underwater blasts use the scaled-up Surface spray plume directly for crisp ballistic water.
        if (water != null && this.count > 1 && !water.capped() && water.depth() < size * 1.5F && this.column == null && BoomConfig.get().mushroomClouds) {
            this.column = WaterColumn.rise(minecraft, level, this.center, water, size, this.silent, this.profile);
        }
        BlastEffects.surge(minecraft, level, this.center, size, this.silent, this.profile, rising != null, water, this.ground, floor, this.column != null, this.count == 1);
        // Pass this.water rather than submerged-only water so waterline blasts keep their half-wet sound blend.
        this.surgedAudio = BoomAudio.surge(minecraft, this.center, size, this.silent, this.profile, this.water);
        if (rising != null && this.cloud == null && BoomConfig.get().mushroomClouds) {
            double span = Math.hypot(Math.hypot(this.maxX - this.minX, this.maxY - this.minY), this.maxZ - this.minZ);
            // Off to the side of the rest, it can't be their fireball.
            boolean burst = isBurst(this.age, this.maxRadius, size, span) && rising.closerThan(this.center, size * 0.5);
            this.cloud = MushroomCloud.rise(minecraft, level, rising, size, this.profile, this.ground, Math.max(floor, Ground.floor(level, rising, size)), burst);
            this.surgedBurstCloud = this.cloud != null && burst;
        }
    }
}
