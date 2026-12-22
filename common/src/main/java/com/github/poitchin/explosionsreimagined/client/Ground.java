package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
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
    /** The ground under a blast, or null if it is too far below (or not loaded) to kick up dust. */
    static @Nullable Ground under(ClientLevel level, Vec3 center, float radius) {
        if (!level.hasChunkAt(BlockPos.containing(center))) {
            return null;
        }
        int red = 0;
        int green = 0;
        int blue = 0;
        int found = 0;
        double top = Double.NaN;
        int down = (int) Math.ceil(radius) + 1;
        int step = Math.max(1, Math.round(radius * 0.4F));
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy >= -down; dy--) {
                    pos.set(Mth.floor(center.x) + dx * step, Mth.floor(center.y) + dy, Mth.floor(center.z) + dz * step);
                    BlockState state = level.getBlockState(pos);
                    int color = state.isAir() ? 0 : state.getMapColor(level, pos).col;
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
        // Grass is green, the dirt it throws up is not: pull every colour some way toward earth.
        return new Ground(top, BlastEffects.mix(red / found << 16 | green / found << 8 | blue / found, 0x8A7460, 0.75F));
    }
}
