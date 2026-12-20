package com.github.poitchin.explosionsreimagined.mixin;

import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BedBlock.class)
public abstract class BedBlockMixin {
    @WrapMethod(method = "destroyOnUse")
    private InteractionResult explosions_reimagined$nameBed(BlockState state, Level level, BlockPos pos, Player player, Operation<InteractionResult> original) {
        return level.isClientSide() ? original.call(state, level, pos, player)
            : Cause.byBlock(state.getBlock(), () -> original.call(state, level, pos, player));
    }
}
