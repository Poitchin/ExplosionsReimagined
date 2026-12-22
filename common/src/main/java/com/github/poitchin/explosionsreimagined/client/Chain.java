package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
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
    /** From here on a single blast takes on more and more of what a {@link #BIG} one does, so that isn't a sudden jump. */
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
    private float nextSurge = BIG;
    private int quiet;
    private MushroomCloud cloud;
    private WaterColumn column;
    /** The water it is going off in, if any: that of the first blast in it that had some. */
    private Water water;
    /** The ground under the first blast, captured before the crater opens underneath it. */
    private Ground ground;
    /** Set while this chain's surge is on the current tick, so the triggering blast doesn't double up its effects. */
    private boolean surged;
    private boolean surgedAudio;
    private boolean surgedOpen;
    private boolean surgedWet;
    private boolean surgedBurstCloud;

    private Chain(Vec3 center, BlastProfile profile) {
        this.center = center;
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

    /** The power of one explosion with the energy of all so far. Energy goes by volume, as in {@link Boom#merge}. */
    float size() {
        return (float) Math.cbrt(this.energy);
    }

    private void add(Boom boom) {
        double more = Math.pow(boom.radius(), 3.0);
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
        return water != null && water.under() > 0.5F;
    }

    /** How high above a blast's centre solid blocks may sit and still count as open sky for a mushroom cloud. */
    static double skyClearance(float size) {
        return Math.max(8.0, Math.min(size * 0.75, 24.0));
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
        for (Chain chain : CHAINS) {
            chain.surged = false;
            chain.surgedAudio = false;
            chain.surgedOpen = false;
            chain.surgedWet = false;
            chain.surgedBurstCloud = false;
        }
        for (Boom boom : booms) {
            Chain chain = matchFor(boom);
            if (chain == null) {
                if (CHAINS.size() >= MAX_CHAINS) {
                    Chain oldest = quietest();
                    if (oldest == null || (oldest.quiet == 0 && boom.radius() < BIG)) {
                        continue;
                    }
                    CHAINS.remove(oldest);
                }
                chain = new Chain(boom.center(), boom.profile());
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

    private static @Nullable Chain matchFor(Boom boom) {
        boolean boomWet = isSubmerged(boom.water());
        Chain nearest = null;
        double best = Double.MAX_VALUE;
        for (Chain chain : CHAINS) {
            if (!joins(chain.center, chain.size(), chain.quiet, isSubmerged(chain.water), boom.center(), boom.radius(), boomWet)) {
                continue;
            }
            double dist = chain.center.distanceToSqr(boom.center());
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

    static @Nullable Chain near(Vec3 center) {
        Chain nearest = null;
        double best = Double.MAX_VALUE;
        for (Chain chain : CHAINS) {
            double reach = REACH + chain.size();
            double dist = chain.center.distanceToSqr(center);
            if (dist < reach * reach && (nearest == null || dist < best || (dist == best && chain.quiet <= nearest.quiet))) {
                nearest = chain;
                best = dist;
            }
        }
        return nearest;
    }

    /** How close a single blast of this power comes to a {@link #BIG} one, 0..1. */
    static float nearBig(float radius) {
        return Math.clamp((radius - NEAR_BIG) / (BIG - NEAR_BIG), 0.0F, 1.0F);
    }

    /** As {@link #nearBig(float)}, for a blast here: 0 in the middle of something big, which has its own flash, wave and rumble. */
    static float nearBigAt(Vec3 center, float radius) {
        return isBigAt(center) ? 0.0F : nearBig(radius);
    }

    /** Whether this is in the middle of something so big that one blast more or less hardly counts. */
    static boolean isBigAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.size() >= BIG;
    }

    /** Whether a chain here already surged on this tick (so its flash, shockwave and ground dust are out). */
    static boolean surgedAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.surged;
    }

    /** Whether a chain here already scheduled its surge audio on this tick. */
    static boolean surgedAudioAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.surgedAudio;
    }

    /** Whether a dry open-air surge already threw up its ground dust ring here on this tick. */
    static boolean surgedOpenAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.surgedOpen;
    }

    /** Whether a wet surge already scheduled the water surface effects here on this tick. */
    static boolean surgedWetAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.surgedWet;
    }

    /** Whether a mushroom cloud is already rising over this spot. */
    static boolean hasCloudAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.cloud != null;
    }

    /** Whether a mushroom cloud born on this tick already acts as the initial fireball for a blast of this size here. */
    static boolean cloudOwnsFireballAt(Vec3 center, float radius) {
        if (radius < BIG) {
            return false;
        }
        Chain chain = near(center);
        return chain != null && chain.surgedBurstCloud;
    }

    static void tick() {
        for (Iterator<Chain> it = CHAINS.iterator(); it.hasNext(); ) {
            Chain chain = it.next();
            chain.surged = false;
            chain.surgedAudio = false;
            chain.surgedOpen = false;
            chain.surgedWet = false;
            chain.surgedBurstCloud = false;
            chain.age++;
            if (chain.cloud != null) {
                chain.cloud.feed(chain.size(), chain.quiet);
                if (chain.cloud.isSpent()) {
                    // Blasts smoke for themselves again, and the next surge raises a new one.
                    chain.cloud = null;
                }
            }
            if (chain.column != null) {
                chain.column.feed(chain.size(), chain.quiet, chain.silent);
            }
            if (++chain.quiet > GAP && chain.nextSurge == BIG) {
                chain.energy *= FADE;
            }
            if (chain.quiet > QUIET) {
                it.remove();
            }
        }
    }

    private void surge(Minecraft minecraft, ClientLevel level) {
        float size = this.size();
        this.nextSurge = size * SURGE_STEP;
        // Ignore tree canopies (client block updates haven't cleared them yet on a single huge blast) and allow more
        // headroom on larger blasts that punch straight through thin roofs or crater rims.
        BlockPos pos = BlockPos.containing(this.center);
        boolean open = level.hasChunkAt(pos)
            && level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()) < this.center.y + skyClearance(size);
        // Under water (where the heightmap never counts as open, as it takes in the water) it throws up water instead.
        Water water = isSubmerged(this.water) ? this.water : null;
        this.surged = true;
        this.surgedOpen = open && water == null;
        this.surgedWet = water != null;
        // Sustained underwater chains raise a WaterColumn that keeps climbing while blasts continue;
        // single big underwater blasts use the scaled-up Surface spray plume directly for crisp ballistic water.
        if (water != null && this.count > 1 && !water.capped() && water.depth() < size * 1.5F && this.column == null && BoomConfig.get().mushroomClouds) {
            this.column = WaterColumn.rise(minecraft, level, this.center, water, size, this.silent, this.profile);
        }
        BlastEffects.surge(minecraft, level, this.center, size, this.silent, this.profile, open, water, this.ground, this.column != null, this.count == 1);
        // Pass this.water rather than submerged-only water so waterline blasts keep their half-wet sound blend.
        this.surgedAudio = BoomAudio.surge(minecraft, this.center, size, this.silent, this.profile, this.water);
        if (water == null && open && this.cloud == null && BoomConfig.get().mushroomClouds) {
            double span = Math.hypot(Math.hypot(this.maxX - this.minX, this.maxY - this.minY), this.maxZ - this.minZ);
            boolean burst = isBurst(this.age, this.maxRadius, size, span);
            this.cloud = MushroomCloud.rise(minecraft, level, this.center, size, this.profile, this.ground, burst);
            this.surgedBurstCloud = this.cloud != null && burst;
        }
    }
}
