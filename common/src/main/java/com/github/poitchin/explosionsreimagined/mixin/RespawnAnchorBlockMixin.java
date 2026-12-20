package com.github.poitchin.explosionsreimagined.mixin;

import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RespawnAnchorBlock.class)
public abstract class RespawnAnchorBlockMixin {
    @WrapMethod(method = "explode")
    private void explosions_reimagined$nameAnchor(BlockState state, ServerLevel level, BlockPos pos, Operation<Void> original) {
        Cause.byBlock(state.getBlock(), () -> original.call(state, level, pos));
    }
}
