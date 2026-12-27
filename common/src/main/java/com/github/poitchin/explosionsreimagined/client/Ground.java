package com.github.poitchin.explosionsreimagined.client;

import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The ground by a blast, for its dust. Looked up as soon as the explosion's packet arrives: the server sends that before
 * it sends the crater, so the ground is still there.
 *
 * @param y     the height of its surface
 * @param color the average colour of what it is made of, pulled toward earth, 0xRRGGBB
 */
public record Ground(double y, int color) {
    /** Up to this height, in the power of a blast, it stands on the ground. */
    private static final float TOUCHING = 0.4F;
    /** From this height on it is up in the air, and nothing of it has to do with the ground. */
    private static final float REACH = 1.5F;
    private static final float MIN_POWER = 2.0F;

    /**
     * How much of a part the ground has in a blast: 1 for one that stands on it, less the higher it is, and 0 up in the air.
     *
     * @param above how high above the ground it is, or NaN if that isn't known: most go off on the ground
     */
    static float near(double above, float power) {
        if (Double.isNaN(above)) {
            return 1.0F;
        }
        double high = above / Math.clamp(power, MIN_POWER, Chain.MAX_SIZE);
        float near = (float) Math.clamp((REACH - high) / (REACH - TOUCHING), 0.0, 1.0);
        return near * near * (3.0F - 2.0F * near);
    }

    /**
     * The colour of the dust a block breaks up into, 0xRRGGBB, or 0 if it has none. Grass is green, but the block is dirt with
     * a little of that on top; so are podzol and mycelium, and all of these, and only these, can have snow on them.
     */
    static int dust(BlockGetter level, BlockPos pos, BlockState state) {
        return (state.hasProperty(BlockStateProperties.SNOWY) ? Blocks.DIRT.defaultMapColor() : state.getMapColor(level, pos)).col;
    }

    /** How far down the ground can still have a part in a blast, in blocks. */
    private static int reach(float power) {
        return (int) Math.ceil(Math.clamp(power, MIN_POWER, Chain.MAX_SIZE) * REACH) + 1;
    }

    /** How far apart to look at the ground under a blast, in blocks. */
    private static int step(float power) {
        return Math.max(1, Math.round(power * 0.4F));
    }

    /**
     * The height of the land or water under a blast: the middle one of a few places, so that a pole or a small platform up
     * in the sky doesn't count as ground, nor a hole as none.
     *
     * @return negative infinity if there is none near enough to matter, NaN if it isn't known, as far away
     */
    static double floor(@Nullable ClientLevel level, Vec3 center, float power) {
        BlockPos middle = BlockPos.containing(center);
        if (level == null || !level.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(middle.getX()), SectionPos.blockToSectionCoord(middle.getZ()))) {
            return Double.NaN;
        }
        double[] floors = new double[9];
        int step = step(power);
        int down = reach(power);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < floors.length; i++) {
            floors[i] = Double.NEGATIVE_INFINITY;
            for (int dy = 0; dy <= down; dy++) {
                pos.set(middle.getX() + (i % 3 - 1) * step, middle.getY() - dy, middle.getZ() + (i / 3 - 1) * step);
                BlockState state = level.getBlockState(pos);
                double top = state.isAir() || state.getBlock() instanceof TntBlock ? 0.0 : Solids.top(level, pos, state);
                if (top > 0.0) {
                    floors[i] = pos.getY() + top;
                    break;
                }
            }
        }
        Arrays.sort(floors);
        return floors[floors.length / 2];
    }

    /**
     * The ground under a blast, or null if it is too far below (or not loaded) to kick up dust.
     *
     * @param wet whether the blast is in water, and the ground the bed of it; else no dust comes up through water
     */
    static @Nullable Ground under(ClientLevel level, Vec3 center, float radius, boolean wet) {
        if (!level.hasChunkAt(BlockPos.containing(center))) {
            return null;
        }
        int red = 0;
        int green = 0;
        int blue = 0;
        int found = 0;
        double top = Double.NaN;
        int down = reach(radius);
        int step = step(radius);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy >= -down; dy--) {
                    pos.set(Mth.floor(center.x) + dx * step, Mth.floor(center.y) + dy, Mth.floor(center.z) + dz * step);
                    BlockState state = level.getBlockState(pos);
                    if (!wet && !state.getFluidState().isEmpty()) {
                        break;
                    }
                    int color = state.isAir() ? 0 : dust(level, pos, state);
                    // TNT is what blows up, not what it stands on: a pile's dust would be red, and hang at the top of the pile.
                    if (color == 0 || state.getBlock() instanceof TntBlock || !state.isCollisionShapeFullBlock(level, pos)) {
                        continue;
                    }
                    red += color >> 16 & 0xFF;
                    green += color >> 8 & 0xFF;
                    blue += color & 0xFF;
                    found++;
                    if (dx == 0 && dz == 0) {
                        top = pos.getY() + 1.0;
                    }
                    break;
                }
            }
        }
        if (found == 0 || Double.isNaN(top)) {
            return null;
        }
        // Broken up fine, everything looks a little like earth.
        return new Ground(top, BlastEffects.mix(red / found << 16 | green / found << 8 | blue / found, 0x8A7460, 0.75F));
    }
}
