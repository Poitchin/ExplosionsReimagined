package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.BoomConfig;
import com.github.poitchin.explosionsreimagined.client.BreakLimit;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelEventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelEventHandler.class)
public abstract class LevelEventHandlerMixin {
    /** Leaves room for the boom when a blast breaks hundreds of blocks at once. */
    @WrapOperation(method = "levelEvent", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;playLocalSound(Lnet/minecraft/core/BlockPos;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void explosions_reimagined$breakSound(ClientLevel level, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch,
        boolean distanceDelay, Operation<Void> original, @Local(argsOnly = true, ordinal = 0) int type) {
        if (type != LevelEvent.PARTICLES_AND_SOUND_DESTROY_BLOCK || !BoomConfig.get().enabled || BreakLimit.SOUNDS.hasRoom(Util.getMillis())) {
            original.call(level, pos, sound, source, volume, pitch, distanceDelay);
        }
    }

    /** And for the cloud: past a certain number of particles the game turns new ones away, and its cap came out thin. */
    @WrapOperation(method = "levelEvent", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;addDestroyBlockEffect(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private void explosions_reimagined$breakParticles(ClientLevel level, BlockPos pos, BlockState state, Operation<Void> original) {
        if (!BoomConfig.get().enabled || BreakLimit.PARTICLES.hasRoom(Util.getMillis())) {
            original.call(level, pos, state);
        }
    }
}
