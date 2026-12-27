package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * One explosion to show. {@link #merge} joins neighbours that go off in the same tick, so a block of TNT reads as one
 * big blast (and costs about as much as one) instead of dozens on top of each other.
 *
 * @param floor the height of the land or water under it, see {@link Ground#floor}
 * @param open  whether it has open sky above it, see {@link Openness#toSky}
 */
public record Boom(Vec3 center, float radius, boolean silent, BlastProfile profile, @Nullable Ground ground, double floor, @Nullable Openness openness,
    @Nullable Water water, boolean open) {
    /** However much goes off together, it is drawn no bigger than this. */
    static final float MAX_RADIUS = 14.0F;

    /** One that is part of no {@link Chain}, for which the sky doesn't matter. */
    Boom(Vec3 center, float radius, boolean silent, BlastProfile profile, @Nullable Ground ground, double floor, @Nullable Openness openness,
        @Nullable Water water) {
        this(center, radius, silent, profile, ground, floor, openness, water, false);
    }

    /**
     * Joins explosions whose fireballs would overlap. Powers add by volume: eight TNT together look twice as wide as one.
     * Dry and submerged ones stay apart, as they do in a {@link Chain}.
     */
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
            double floor = seed.floor;
            Openness openness = seed.openness;
            Water water = seed.water;
            boolean open = seed.open;
            for (int i = 0; i < left.size(); ) {
                Boom other = left.get(i);
                double reach = (seed.radius + other.radius) * 0.75;
                boolean alike = Chain.isSubmerged(water) == Chain.isSubmerged(other.water);
                if (alike && other.center.distanceToSqr(seed.center) < reach * reach) {
                    double more = cube(other.radius);
                    volume += more;
                    weighted = weighted.add(other.center.scale(more));
                    silent &= other.silent;
                    ground = ground == null ? other.ground : ground;
                    floor = Double.isNaN(floor) ? other.floor : floor;
                    openness = openness == null ? other.openness : openness;
                    if (other.water != null && (water == null || other.water.under() > water.under())) {
                        water = other.water;
                    }
                    open |= other.open;
                    left.remove(i);
                } else {
                    i++;
                }
            }
            merged.add(new Boom(weighted.scale(1.0 / volume), Math.min((float) Math.cbrt(volume), Math.max(MAX_RADIUS, seed.radius)), silent, seed.profile,
                ground, floor, openness, water, open));
        }
        return merged;
    }

    Boom withProfile(BlastProfile profile, boolean silent) {
        return new Boom(this.center, this.radius, silent, profile, this.ground, this.floor, this.openness, this.water, this.open);
    }

    /** Looks again for ground under one that was joined from others: it reaches further down than each of those did. */
    Boom grounded(ClientLevel level) {
        if (this.floor != Double.NEGATIVE_INFINITY) {
            return this;
        }
        Ground ground = this.ground == null ? Ground.under(level, this.center, this.radius, this.water != null) : this.ground;
        return new Boom(this.center, this.radius, this.silent, this.profile, ground, Ground.floor(level, this.center, this.radius), this.openness, this.water,
            this.open);
    }

    /** How much of a part the ground has in it, 0 up in the air to 1 on the ground. */
    float nearGround() {
        return Ground.near(this.center.y - this.floor, this.radius);
    }

    /** The chain it is part of, once that has taken it in. */
    Chain chain() {
        return Chain.at(this.center, Chain.isSubmerged(this.water));
    }

    private static double cube(float radius) {
        return (double) radius * radius * radius;
    }
}
