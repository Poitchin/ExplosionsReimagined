package com.github.poitchin.explosionsreimagined.blast;

import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * How hot a blast leaves the ground, and for how long. Clients draw embers by it and the server burns feet by it
 * ({@link HotGround}), so that what glows is what hurts.
 *
 * @param burn     how long its fire burns, next to that of TNT
 * @param strength how brightly its embers glow, up to 1.15
 */
public record Heat(float burn, float strength) {
    /** The biggest blast that still leaves a bigger mark than a smaller one. */
    public static final float MAX_RADIUS = 32.0F;
    /** Blasts this soon after another, in ticks, add to its mark if they are close. */
    public static final float MERGE_WINDOW = 60.0F;
    /** How long after a blast the ground may still change, as rubble lands, in ticks. */
    public static final float SETTLED = 50.0F;
    /** How much of the heat is gone by the time the last embers go out. */
    private static final float COOLING = 0.95F;
    /** An ember this warm still glows. */
    private static final float GLOWS = 0.06F;

    /** From this power on, craters grow slower than the blasts that dig them, and so do their marks. */
    private static final float BIG = 12.0F;
    private static final float GROWTH = 0.7F;
    private static final Heat USUAL = of(1.0F, 1.0F, 1.0F);

    /** By how much fire and how many embers a blast has, next to TNT. */
    public static Heat of(float burn, float fire, float embers) {
        return new Heat(burn, Math.clamp(fire * 0.65F + embers * 0.25F, 0.0F, 1.15F));
    }

    /** Keeps the hotter and longer-burning of two merged blasts. */
    public static Heat hotter(Heat first, Heat second) {
        return new Heat(Math.max(first.burn, second.burn), Math.max(first.strength, second.strength));
    }

    /** As in the mod's own blast profiles, which only clients have. What a resource pack changes there, the server can't know. */
    public static Heat of(Cause cause) {
        if (cause.block() instanceof BedBlock) {
            return of(1.6F, 1.35F, 1.7F);
        } else if (cause.block() == Blocks.RESPAWN_ANCHOR) {
            return of(1.3F, 1.3F, 1.6F);
        } else if (cause.entity() == EntityTypes.CREEPER) {
            return cause.charged() ? of(0.8F, 1.1F, 2.0F) : of(0.75F, 0.9F, 0.5F);
        } else if (cause.entity() == EntityTypes.END_CRYSTAL) {
            return of(0.8F, 1.1F, 1.8F);
        } else if (cause.entity() == EntityTypes.FIREBALL) {
            return of(1.5F, 1.5F, 2.0F);
        } else if (cause.entity() == EntityTypes.SULFUR_CUBE) {
            return of(0.9F, 1.0F, 1.0F);
        } else if (cause.entity() == EntityTypes.WITHER) {
            return of(1.2F, 1.2F, 1.4F);
        } else if (cause.entity() == EntityTypes.WITHER_SKULL) {
            return of(0.8F, 0.8F, 0.8F);
        }
        return USUAL;
    }

    /** How long the embers of a blast this big glow, in ticks. */
    public int ticks(float radius) {
        return Math.clamp(Math.round((240.0F + radius * 14.0F) * this.burn), 160, 480);
    }

    /** How warm an ember must have been at first to still glow at this age, 0 to 1. */
    public float coldest(float age, float radius) {
        return (GLOWS + COOLING * age / this.ticks(radius)) / Math.clamp(this.strength, 0.01F, 1.0F);
    }

    /** How far from its middle a blast marks the ground, in blocks: the crater, and a charred rim around it. */
    public static float reach(float radius) {
        float reach = Math.min(radius, BIG) * 1.65F + 1.4F;
        return radius <= BIG ? reach : reach * (float) Math.pow(Math.min(radius, MAX_RADIUS) / BIG, GROWTH);
    }

    /** How near two blasts must be to share a mark. */
    public static double mergeReach(float one, float other) {
        return (reach(one) + reach(other)) * 0.42;
    }

    /** Marks are a little flatter than they are wide. */
    public static double distance(Vec3 center, double x, double y, double z) {
        double dx = x - center.x;
        double dy = (y - center.y) * 1.05;
        double dz = z - center.z;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** How hot it is at first at this share of the reach from the middle: all of it in the crater, and nothing out on the rim. */
    public static float at(float share) {
        float t = Math.clamp((0.64F - share) / 0.44F, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }
}
