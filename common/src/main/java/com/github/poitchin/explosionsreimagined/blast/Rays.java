package com.github.poitchin.explosionsreimagined.blast;

import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.world.phys.Vec3;

/**
 * Ray directions for explosions: vanilla's 16x16x16 cube faces ({@link #ALL}), plus uniform Fibonacci-sphere sets
 * ({@link #forRadius}) that scale up with blast size so large craters don't develop ray-gap walls or ridges.
 */
final class Rays {
    /** Vanilla's step along a ray, in blocks, and what each step costs the blast whatever it passes through. */
    static final double STEP = 0.3;
    static final float STEP_COST = 0.22500001F;
    static final Vec3[] ALL = all();

    private static final double GOLDEN_ANGLE = Math.PI * (3.0 - Math.sqrt(5.0));
    private static final float[] TIER_RADIUS = {8.0F, 16.0F, 32.0F, Float.MAX_VALUE};
    private static final int[] TIER_COUNT = {1352, 2000, 3200, 4500};
    private static final AtomicReferenceArray<Vec3[]> SPHERES = new AtomicReferenceArray<>(TIER_COUNT.length);

    private Rays() {
    }

    /** Uniformly spaced rays dense enough to pierce every block out to a crater of this radius. */
    static Vec3[] forRadius(float radius) {
        int tier = 0;
        while (radius > TIER_RADIUS[tier]) {
            tier++;
        }
        Vec3[] rays = SPHERES.get(tier);
        if (rays == null) {
            rays = sphere(TIER_COUNT[tier]);
            SPHERES.compareAndSet(tier, null, rays);
            rays = SPHERES.get(tier);
        }
        return rays;
    }

    private static Vec3[] sphere(int count) {
        Vec3[] rays = new Vec3[count];
        for (int i = 0; i < count; i++) {
            double y = 1.0 - (2.0 * i + 1.0) / count;
            double ring = Math.sqrt(Math.max(1.0 - y * y, 0.0));
            double angle = GOLDEN_ANGLE * i;
            rays[i] = new Vec3(Math.cos(angle) * ring, y, Math.sin(angle) * ring);
        }
        return rays;
    }

    private static Vec3[] all() {
        Vec3[] rays = new Vec3[16 * 16 * 16 - 14 * 14 * 14];
        int next = 0;
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    if (x == 0 || x == 15 || y == 0 || y == 15 || z == 0 || z == 15) {
                        rays[next++] = new Vec3(x / 7.5 - 1.0, y / 7.5 - 1.0, z / 7.5 - 1.0).normalize();
                    }
                }
            }
        }
        return rays;
    }
}
