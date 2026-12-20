package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Explosions setting each other off, taken as one event that grows. Every blast adds its energy; each time the whole has
 * become half as big again it surges, with a flash, a wave and a thump of that size. Once it is big enough, and under
 * open sky, it raises a {@link MushroomCloud}. One very big explosion does so by itself.
 */
final class Chain {
    /** The size, in an explosion's power, at which it becomes more than the sum of its blasts: 27 TNT, or one blast of power 12. */
    static final float BIG = 12.0F;
    private static final float SURGE_STEP = 1.5F;
    /** It is over after this long without a blast, in ticks. */
    private static final int QUIET = 40;
    private static final double REACH = 40.0;
    private static final int MAX_CHAINS = 4;

    private static final List<Chain> CHAINS = new ArrayList<>();

    private final BlastProfile profile;
    private Vec3 center;
    private double energy;
    private boolean silent = true;
    private float nextSurge = BIG;
    private int quiet;
    private MushroomCloud cloud;
    private WaterColumn column;
    /** The water it is going off in, if any: that of the first blast in it that had some. */
    private Water water;

    private Chain(Vec3 center, BlastProfile profile) {
        this.center = center;
        this.profile = profile;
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
        this.center = this.center.lerp(boom.center(), more / this.energy);
        this.silent &= boom.silent();
        this.quiet = 0;
        if (boom.water() != null && (this.water == null || boom.water().under() > this.water.under())) {
            this.water = boom.water();
        }
    }

    /** Takes in the blasts of this tick, before they are merged. */
    static void feed(Minecraft minecraft, ClientLevel level, List<Boom> booms) {
        for (Boom boom : booms) {
            Chain chain = near(boom.center());
            if (chain == null) {
                if (CHAINS.size() >= MAX_CHAINS) {
                    continue;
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

    private static Chain near(Vec3 center) {
        Chain nearest = null;
        for (Chain chain : CHAINS) {
            double reach = REACH + chain.size();
            if (chain.center.distanceToSqr(center) < reach * reach
                && (nearest == null || chain.center.distanceToSqr(center) < nearest.center.distanceToSqr(center))) {
                nearest = chain;
            }
        }
        return nearest;
    }

    /** Whether this is in the middle of something so big that one blast more or less hardly counts. */
    static boolean isBigAt(Vec3 center) {
        Chain chain = near(center);
        return chain != null && chain.size() >= BIG;
    }

    static void tick() {
        for (Iterator<Chain> it = CHAINS.iterator(); it.hasNext(); ) {
            Chain chain = it.next();
            if (chain.cloud != null) {
                chain.cloud.feed(chain.size(), chain.quiet);
            }
            if (chain.column != null) {
                chain.column.feed(chain.size(), chain.quiet);
            }
            if (++chain.quiet > QUIET) {
                it.remove();
            }
        }
    }

    private void surge(Minecraft minecraft, ClientLevel level) {
        float size = this.size();
        this.nextSurge = size * SURGE_STEP;
        // By now there is a crater where the ground was. Only check open sky when the chunk is loaded on this client.
        BlockPos pos = BlockPos.containing(this.center);
        boolean open = level.hasChunkAt(pos) && level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) < this.center.y + 8.0;
        // Under water (where the heightmap never counts as open, as it takes in the water) it throws up water instead.
        Water water = this.water != null && this.water.under() > 0.5F ? this.water : null;
        BlastEffects.surge(minecraft, level, this.center, size, this.silent, this.profile, open, water);
        BoomAudio.surge(minecraft, this.center, size, this.silent, this.profile, water);
        if (water != null) {
            if (!water.capped() && water.depth() < size * 1.5F && this.column == null && BoomConfig.get().mushroomClouds) {
                this.column = WaterColumn.rise(minecraft, level, this.center, water, size, this.profile);
            }
        } else if (open && this.cloud == null && BoomConfig.get().mushroomClouds) {
            this.cloud = MushroomCloud.rise(minecraft, level, this.center, size, this.profile);
        }
    }
}
