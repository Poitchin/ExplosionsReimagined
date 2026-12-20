package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Whether a point is inside something solid: all the collision that smoke and flying debris need, and cheap. */
final class Solids {
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private Solids() {
    }

    /** Client thread only (it reuses one position). */
    static boolean at(ClientLevel level, double x, double y, double z) {
        POS.set(Mth.floor(x), Mth.floor(y), Mth.floor(z));
        BlockState state = level.getBlockState(POS);
        if (state.isAir()) {
            return false;
        }
        VoxelShape shape = state.getCollisionShape(level, POS);
        if (shape.isEmpty()) {
            return false;
        }
        AABB box = shape.bounds();
        return box.contains(x - POS.getX(), y - POS.getY(), z - POS.getZ());
    }

    /** Whether something living in this medium can't go to this point: smoke doesn't enter water, nor churned water air. */
    static boolean blocks(ClientLevel level, double x, double y, double z, Medium medium) {
        if (at(level, x, y, z)) {
            return true;
        }
        // POS is still the block just looked at.
        FluidState fluid = level.getBlockState(POS).getFluidState();
        // The top of a block of water counts as water for what lives in it, so it can't slip out through it under ice.
        boolean water = fluid.is(FluidTags.WATER) && (medium == Medium.WATER || y - POS.getY() <= fluid.getHeight(level, POS));
        return medium == Medium.AIR ? water : !water;
    }

    /** What a particle moves through. */
    enum Medium {
        AIR, WATER
    }
}
