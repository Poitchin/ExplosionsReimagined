package com.github.poitchin.explosionsreimagined.blast;

import net.minecraft.world.phys.Vec3;

/** The directions vanilla sends an explosion out in: through each point on the faces of a 16x16x16 cube. */
final class Rays {
    /** Vanilla's step along a ray, in blocks, and what each step costs the blast whatever it passes through. */
    static final double STEP = 0.3;
    static final float STEP_COST = 0.22500001F;
    static final Vec3[] ALL = all();

    private Rays() {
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
