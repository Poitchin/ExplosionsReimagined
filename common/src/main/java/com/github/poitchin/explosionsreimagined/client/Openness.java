package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * How much room a blast has in each direction. In a tunnel its fire and dust can only go along it, so they go further
 * and faster. Looked up as the explosion's packet arrives.
 *
 * @param room     for each of {@link #WAYS}, how far it is open, 0..1 of how far we looked
 * @param confined 0 in the open or on open ground, 1 in a tunnel or closed room
 */
public record Openness(float[] room, float confined) {
    private static final int COUNT = 96;
    private static final Vec3[] WAYS = ways();

    /** Directions spread evenly over a sphere. */
    private static Vec3[] ways() {
        Vec3[] ways = new Vec3[COUNT];
        for (int i = 0; i < COUNT; i++) {
            double y = 1.0 - 2.0 * (i + 0.5) / COUNT;
            double flat = Math.sqrt(1.0 - y * y);
            double angle = i * Math.PI * (3.0 - Math.sqrt(5.0));
            ways[i] = new Vec3(Math.cos(angle) * flat, y, Math.sin(angle) * flat);
        }
        return ways;
    }

    static @Nullable Openness around(ClientLevel level, Vec3 center, float radius) {
        if (!level.hasChunkAt(BlockPos.containing(center))) {
            return null;
        }
        float[] room = new float[COUNT];
        int blocked = 0;
        double look = Math.min(radius * 2.5, 20.0);
        for (int i = 0; i < COUNT; i++) {
            Vec3 way = WAYS[i];
            double far = 0.25;
            while (far < look && !Solids.at(level, center.x + way.x * far, center.y + 0.3 + way.y * far, center.z + way.z * far)) {
                far += 0.5;
            }
            room[i] = (float) Math.min(far / look, 1.0);
            if (far < radius * 1.5) {
                blocked++;
            }
        }
        return new Openness(room, Math.clamp(((float) blocked / COUNT - 0.66F) / 0.24F, 0.0F, 1.0F));
    }

    /** A direction that likely leads out: the roomiest of a few, slightly off it. */
    Vec3 wayOut(RandomSource random) {
        int best = random.nextInt(COUNT);
        for (int i = 0; i < 7; i++) {
            int other = random.nextInt(COUNT);
            if (this.room[other] > this.room[best]) {
                best = other;
            }
        }
        return WAYS[best].add((random.nextDouble() - 0.5) * 0.12, (random.nextDouble() - 0.5) * 0.12, (random.nextDouble() - 0.5) * 0.12);
    }

    /** How much faster things go out along {@link #wayOut}. */
    double push() {
        return Mth.lerp(this.confined, 1.0, 2.6);
    }
}
