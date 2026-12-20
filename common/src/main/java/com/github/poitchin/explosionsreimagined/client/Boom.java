package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * One explosion to show. {@link #merge} joins neighbours that go off in the same tick, so a block of TNT reads as one
 * big blast (and costs about as much as one) instead of dozens on top of each other.
 */
public record Boom(Vec3 center, float radius, boolean silent, BlastProfile profile, @Nullable Ground ground, @Nullable Openness openness,
    @Nullable Water water) {
    /** However much goes off together, it is drawn no bigger than this. */
    static final float MAX_RADIUS = 14.0F;

    /** Joins explosions whose fireballs would overlap. Powers add by volume: eight TNT together look twice as wide as one. */
    public static List<Boom> merge(List<Boom> booms) {
        List<Boom> left = new ArrayList<>(booms);
        left.sort((a, b) -> Float.compare(b.radius, a.radius));
        List<Boom> merged = new ArrayList<>();
        while (!left.isEmpty()) {
            Boom seed = left.removeFirst();
            double volume = cube(seed.radius);
            Vec3 weighted = seed.center.scale(volume);
            boolean silent = seed.silent;
            // The biggest sets the tone.
            Ground ground = seed.ground;
            Openness openness = seed.openness;
            Water water = seed.water;
            for (int i = 0; i < left.size(); ) {
                Boom other = left.get(i);
                double reach = (seed.radius + other.radius) * 0.75;
                if (other.center.distanceToSqr(seed.center) < reach * reach) {
                    double more = cube(other.radius);
                    volume += more;
                    weighted = weighted.add(other.center.scale(more));
                    silent &= other.silent;
                    ground = ground == null ? other.ground : ground;
                    openness = openness == null ? other.openness : openness;
                    water = water == null ? other.water : water;
                    left.remove(i);
                } else {
                    i++;
                }
            }
            merged.add(new Boom(weighted.scale(1.0 / volume), Math.min((float) Math.cbrt(volume), Math.max(MAX_RADIUS, seed.radius)), silent, seed.profile,
                ground, openness, water));
        }
        return merged;
    }

    Boom withProfile(BlastProfile profile, boolean silent) {
        return new Boom(this.center, this.radius, silent, profile, this.ground, this.openness, this.water);
    }

    private static double cube(float radius) {
        return (double) radius * radius * radius;
    }
}
