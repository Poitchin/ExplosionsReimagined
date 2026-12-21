package com.github.poitchin.explosionsreimagined.blast;

import it.unimi.dsi.fastutil.longs.Long2FloatMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * Picks which blocks a blast breaks, given how many. Vanilla's rays, all from one point low on the ground, dig a box with
 * a flat floor. These start from a point lifted toward the open side, which makes the same number of blocks a bowl:
 * wide at the rim, deepest in the middle. What a block is made of counts as in vanilla, so hard ground still gives less
 * and obsidian still holds. With walls all around, air costs the blast less, so it runs on along the tunnel.
 *
 * <p>Knows nothing of the game's levels, so that it can be tested without one.
 */
final class Crater {
    /** What the blast meets at a place. */
    interface Terrain {
        /** The block's explosion resistance, or {@link #NOTHING} for air. */
        float resistance(BlockPos pos);

        /** Whether the block there may be picked, with this much of the blast left when it gets there. */
        boolean breakable(BlockPos pos, float power);
    }

    static final float NOTHING = -1.0F;
    /** Vanilla's rays start with 0.7 to 1.3 times the power; no block is picked that its strongest couldn't break. */
    private static final float STRONGEST = 1.3F;
    private static final double LIFT = 0.2;
    /** How much being near counts, next to how easily the blast gets there. More is rounder and deeper. */
    private static final double ROUNDNESS = 1.5;
    /** How ragged the rim is. */
    private static final double RAGGED = 0.1;
    /** In a tunnel, the share of its cost that air loses. */
    private static final float CHANNELLED = 0.45F;

    /**
     * How walled in a blast is.
     *
     * @param confined 0 in the open or on open ground, 1 in a tunnel or a closed room
     * @param open     the way out: the mean of the directions with nothing in them, shorter the more they cancel out
     */
    record Surroundings(double confined, Vec3 open) {
        static Surroundings around(Vec3 center, float radius, Terrain terrain) {
            int blocked = 0;
            int looked = 0;
            Vec3 open = Vec3.ZERO;
            // Every third will do; probing past 24 blocks adds no information about confinement.
            double probe = Math.min(radius, 16.0F) * 1.5;
            Vec3[] rays = Rays.forRadius(4.0F);
            for (int i = 0; i < rays.length; i += 3) {
                Vec3 ray = rays[i];
                boolean hit = false;
                for (double far = 0.0; far < probe && !hit; far += 0.5) {
                    hit = terrain.resistance(BlockPos.containing(center.x + ray.x * far, center.y + ray.y * far, center.z + ray.z * far)) >= 0.0F;
                }
                looked++;
                if (hit) {
                    blocked++;
                } else {
                    open = open.add(ray);
                }
            }
            return new Surroundings(Math.clamp(((double) blocked / looked - 0.66) / 0.28, 0.0, 1.0), open.scale(1.0 / looked));
        }
    }

    private record Candidate(BlockPos pos, double score) {
    }

    private Crater() {
    }

    /** The {@code count} blocks to break, or fewer if the blast can't reach that many. */
    static List<BlockPos> pick(Vec3 center, float radius, int count, Terrain level) {
        Terrain terrain = remembering(level);
        Surroundings around = Surroundings.around(center, radius, terrain);
        Vec3 from = lifted(center, radius, around.open, terrain);
        float budget = radius * STRONGEST;
        double roundness = ROUNDNESS * (1.0 - around.confined);
        DoubleNoise rim = new DoubleNoise(center);

        List<Candidate> candidates = new ArrayList<>();
        for (Long2FloatMap.Entry reached : costs(from, radius, budget, 1.0F - CHANNELLED * (float) around.confined, terrain).long2FloatEntrySet()) {
            BlockPos pos = BlockPos.of(reached.getLongKey());
            float cost = reached.getFloatValue();
            if (terrain.breakable(pos, budget - cost)) {
                Vec3 way = Vec3.atCenterOf(pos).subtract(from);
                double far = Math.max(way.length(), 0.01);
                candidates.add(new Candidate(pos, (cost + roundness * far) * (1.0 + RAGGED * rim.at(way.scale(1.0 / far)))));
            }
        }
        // The position breaks ties, so the same blast always digs the same crater.
        candidates.sort(Comparator.comparingDouble(Candidate::score).thenComparing(Candidate::pos));
        return candidates.stream().limit(count).map(Candidate::pos).toList();
    }

    /** What the cheapest ray to each block has spent on getting into it. */
    private static Long2FloatOpenHashMap costs(Vec3 from, float radius, float budget, float airShare, Terrain terrain) {
        Long2FloatOpenHashMap costs = new Long2FloatOpenHashMap();
        costs.defaultReturnValue(Float.MAX_VALUE);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        float airStepCost = Rays.STEP_COST * airShare;
        for (Vec3 ray : Rays.forRadius(radius)) {
            castRay(from, ray, budget, airStepCost, terrain, costs, pos);
        }
        // For large blasts, rays can separate past a block width near the rim: fire targeted rays straight through any
        // unvisited solid block flanked on opposite sides by reached blocks so shielding stays exact with zero gaps.
        if (radius > 10.0F) {
            fillGaps(from, budget, airStepCost, terrain, costs, pos);
        }
        return costs;
    }

    private static void fillGaps(Vec3 from, float budget, float airStepCost, Terrain terrain, Long2FloatOpenHashMap costs,
        BlockPos.MutableBlockPos pos) {
        LongOpenHashSet checked = new LongOpenHashSet();
        for (int pass = 0; pass < 2; pass++) {
            int before = costs.size();
            long[] reached = costs.keySet().toLongArray();
            for (long key : reached) {
                int x = BlockPos.getX(key);
                int y = BlockPos.getY(key);
                int z = BlockPos.getZ(key);
                probeGap(from, x + 1, y, z, x + 2, y, z, budget, airStepCost, terrain, costs, checked, pos);
                probeGap(from, x, y + 1, z, x, y + 2, z, budget, airStepCost, terrain, costs, checked, pos);
                probeGap(from, x, y, z + 1, x, y, z + 2, budget, airStepCost, terrain, costs, checked, pos);
            }
            if (costs.size() == before) {
                break;
            }
        }
    }

    private static void probeGap(Vec3 from, int gx, int gy, int gz, int ox, int oy, int oz, float budget, float airStepCost,
        Terrain terrain, Long2FloatOpenHashMap costs, LongOpenHashSet checked, BlockPos.MutableBlockPos pos) {
        long gap = BlockPos.asLong(gx, gy, gz);
        if (costs.containsKey(gap) || !costs.containsKey(BlockPos.asLong(ox, oy, oz)) || !checked.add(gap)) {
            return;
        }
        pos.set(gx, gy, gz);
        float resistance = terrain.resistance(pos);
        if (resistance < 0.0F || (resistance + 0.3F) * 0.3F >= budget) {
            return;
        }
        Vec3 to = new Vec3(gx + 0.5 - from.x, gy + 0.5 - from.y, gz + 0.5 - from.z);
        double len = to.length();
        if (len > 1.0E-6) {
            castRay(from, to.scale(1.0 / len), budget, airStepCost, terrain, costs, pos);
        }
    }

    private static void castRay(Vec3 from, Vec3 ray, float budget, float airStepCost, Terrain terrain,
        Long2FloatOpenHashMap costs, BlockPos.MutableBlockPos pos) {
        float spent = 0.0F;
        double x = from.x;
        double y = from.y;
        double z = from.z;
        double dx = ray.x * Rays.STEP;
        double dy = ray.y * Rays.STEP;
        double dz = ray.z * Rays.STEP;
        int lastX = Integer.MIN_VALUE;
        int lastY = Integer.MIN_VALUE;
        int lastZ = Integer.MIN_VALUE;
        float lastResistance = NOTHING;
        while (spent < budget) {
            int bx = Mth.floor(x);
            int by = Mth.floor(y);
            int bz = Mth.floor(z);
            if (bx != lastX || by != lastY || bz != lastZ) {
                lastX = bx;
                lastY = by;
                lastZ = bz;
                pos.set(bx, by, bz);
                lastResistance = terrain.resistance(pos);
                if (lastResistance >= 0.0F) {
                    spent += (lastResistance + 0.3F) * 0.3F;
                    long key = pos.asLong();
                    if (spent < budget && spent < costs.get(key)) {
                        costs.put(key, spent);
                    }
                    spent += Rays.STEP_COST;
                } else {
                    spent += airStepCost;
                }
            } else if (lastResistance >= 0.0F) {
                spent += (lastResistance + 0.3F) * 0.3F + Rays.STEP_COST;
            } else {
                spent += airStepCost;
            }
            x += dx;
            y += dy;
            z += dz;
        }
    }

    /** The point the blast is measured from: off the ground or wall it lies against, if there is room. */
    private static Vec3 lifted(Vec3 center, float radius, Vec3 open, Terrain terrain) {
        double length = open.length();
        if (length < 0.05) {
            return center;
        }
        Vec3 way = open.scale(1.0 / length);
        double wanted = radius * LIFT * Math.min(1.0, length / 0.25);
        double far = 0.0;
        while (far < wanted && terrain.resistance(BlockPos.containing(center.add(way.scale(far + 0.55)))) < 0.0F) {
            far += 0.25;
        }
        return center.add(way.scale(Math.min(far, wanted)));
    }

    /** Many rays cross each block; the level is asked about it once. */
    private static Terrain remembering(Terrain level) {
        Long2FloatOpenHashMap known = new Long2FloatOpenHashMap();
        known.defaultReturnValue(Float.NaN);
        return new Terrain() {
            @Override
            public float resistance(BlockPos pos) {
                long key = pos.asLong();
                float resistance = known.get(key);
                if (Float.isNaN(resistance)) {
                    resistance = level.resistance(pos);
                    known.put(key, resistance);
                }
                return resistance;
            }

            @Override
            public boolean breakable(BlockPos pos, float power) {
                return level.breakable(pos, power);
            }
        };
    }

    /** A gentle, smooth unevenness over directions, about -1..1, its own for each place. */
    private static final class DoubleNoise {
        private static final int WAVES = 5;
        private final Vec3[] waves = new Vec3[WAVES];
        private final double[] phases = new double[WAVES];

        DoubleNoise(Vec3 center) {
            RandomSource random = RandomSource.create(center.hashCode());
            for (int i = 0; i < WAVES; i++) {
                this.waves[i] = new Vec3(random.nextGaussian() * 2.2, random.nextGaussian() * 2.2, random.nextGaussian() * 2.2);
                this.phases[i] = random.nextDouble() * Math.PI * 2.0;
            }
        }

        double at(Vec3 direction) {
            double sum = 0.0;
            for (int i = 0; i < WAVES; i++) {
                sum += Math.sin(this.waves[i].dot(direction) + this.phases[i]);
            }
            return sum / WAVES * 2.0;
        }
    }
}
