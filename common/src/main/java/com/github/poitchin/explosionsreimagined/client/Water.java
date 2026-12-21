package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The water a blast went off in, or beside. Looked up as the explosion's packet arrives, like {@link Ground}. Nothing here
 * changes what the explosion does: vanilla's water already stops it breaking blocks.
 *
 * @param under   how much of the fireball is under water: 0 dry, 1 all of it
 * @param surface the height of the water's top over (or just under) the blast
 * @param depth   how far under that top the blast is, 0 if it is above it
 * @param spread  how much of the water round about is open water as deep as this, 0..1: little for a puddle
 * @param capped  whether ice or another solid block lies on the water over it, so nothing comes up through
 * @param color   the water's colour where it is, 0xRRGGBB
 */
public record Water(float under, double surface, float depth, float spread, boolean capped, int color) {
    /** Deeper than this the top isn't looked for: the blast is simply deep. */
    private static final int MAX_DEPTH = 48;
    /** Cap on blast radius for submersion/puddle/spread checks so normal lakes and oceans properly smother huge blasts. */
    private static final float MAX_WET_RADIUS = 8.0F;

    /** The water at a blast, or null if there is none to speak of. */
    static @Nullable Water at(ClientLevel level, Vec3 center, float radius) {
        BlockPos start = BlockPos.containing(center);
        if (!level.hasChunkAt(start)) {
            return null;
        }
        float wetRadius = Math.min(radius, MAX_WET_RADIUS);
        BlockPos.MutableBlockPos pos = start.mutable();
        double surface;
        if (isWater(level, pos)) {
            int up = 0;
            while (up < MAX_DEPTH && isWater(level, pos.move(0, 1, 0))) {
                up++;
            }
            if (up >= MAX_DEPTH) {
                surface = center.y + MAX_DEPTH;
            } else {
                pos.move(0, -1, 0);
                surface = pos.getY() + level.getFluidState(pos).getHeight(level, pos);
            }
        } else {
            // In the air: water only counts if it is reached on the way down before anything solid.
            int down = (int) Math.ceil(wetRadius * 0.5F) + 1;
            surface = Double.NaN;
            for (int i = 0; i <= down; i++) {
                if (isWater(level, pos)) {
                    surface = pos.getY() + level.getFluidState(pos).getHeight(level, pos);
                    break;
                }
                BlockState state = level.getBlockState(pos);
                if (!state.isAir() && !state.getCollisionShape(level, pos).isEmpty()) {
                    return null;
                }
                pos.move(0, -1, 0);
            }
            if (Double.isNaN(surface)) {
                return null;
            }
        }
        // A puddle can't swallow a blast: only as much of it is wet as there is water to be wet in.
        int column = 0;
        pos.set(start.getX(), Mth.floor(surface - 0.05), start.getZ());
        while (column < wetRadius * 2.0F && isWater(level, pos)) {
            column++;
            pos.move(0, -1, 0);
        }
        float under = under(surface, center.y, radius) * Math.clamp(column / (wetRadius * 0.75F), 0.0F, 1.0F);
        if (under <= 0.02F) {
            return null;
        }
        int top = Mth.floor(surface - 0.05);
        BlockPos above = new BlockPos(start.getX(), top + 1, start.getZ());
        BlockState cap = level.getBlockState(above);
        boolean capped = !isWater(level, above) && cap.isCollisionShapeFullBlock(level, above);
        int open = 0;
        int step = Math.max(1, Math.round(wetRadius * 0.4F));
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (isWater(level, pos.set(start.getX() + dx * step, top, start.getZ() + dz * step))) {
                    open++;
                }
            }
        }
        int color = BiomeColors.getAverageWaterColor(level, new BlockPos(start.getX(), top, start.getZ())) & 0xFFFFFF;
        return new Water(under, surface, (float) Math.max(surface - center.y, 0.0), open / 25.0F, capped, color);
    }

    /** Under water, at the surface or not: from where the top of the water is in the fireball. */
    public static float under(double surface, double y, float radius) {
        float r = Math.min(radius, MAX_WET_RADIUS);
        return (float) Math.clamp((surface - (y - r * 0.5)) / r, 0.0, 1.0);
    }

    /** The top of the water at or just under a point, or NaN if there is none there. */
    static double top(ClientLevel level, double x, double y, double z) {
        BlockPos.MutableBlockPos pos = BlockPos.containing(x, y, z).mutable();
        for (int i = 0; i < 2; i++) {
            FluidState fluid = level.getFluidState(pos);
            if (fluid.is(FluidTags.WATER)) {
                return pos.getY() + fluid.getHeight(level, pos);
            }
            pos.move(0, -1, 0);
        }
        return Double.NaN;
    }

    private static boolean isWater(ClientLevel level, BlockPos pos) {
        FluidState fluid = level.getFluidState(pos);
        return fluid.is(FluidTags.WATER);
    }

    /** The share of a blast's parts that are its dry ones. */
    static float dry(@Nullable Water water) {
        return water == null ? 1.0F : 1.0F - water.under;
    }

    /** The share that are its wet ones. */
    static float wet(@Nullable Water water) {
        return water == null ? 0.0F : water.under;
    }
}
