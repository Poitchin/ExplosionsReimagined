package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.Scorch;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    /** So that scorched ground is only looked over when a block of it changes, not all the time. */
    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void explosions_reimagined$scorch(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        Scorch.blockChanged(pos);
    }
}
