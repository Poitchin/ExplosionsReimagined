package com.github.poitchin.explosionsreimagined.mixin;

import com.github.poitchin.explosionsreimagined.BlastServer;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.github.poitchin.explosionsreimagined.blast.HotGround;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
    /**
     * Once vanilla has carried out an explosion, tells the clients with the mod about it. Wraps the call rather than
     * reading the explosion from a local variable: NeoForge patches this method, and the variable isn't found there.
     */
    @WrapOperation(method = "explode", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/ServerExplosion;explode()I"))
    private int explosions_reimagined$tellClients(
        ServerExplosion explosion, Operation<Integer> original, @Local(argsOnly = true) Entity source, @Local(argsOnly = true) DamageSource damage,
        @Local(argsOnly = true) boolean fire, @Local(argsOnly = true) Holder<SoundEvent> sound
    ) {
        int blocks = original.call(explosion);
        BlastServer.exploded((ServerLevel) (Object) this, explosion, sound, source != null && source.isSilent(), Cause.of(source, damage, fire));
        return blocks;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void explosions_reimagined$burnFeet(CallbackInfo info) {
        ServerLevel level = (ServerLevel) (Object) this;
        if (level.tickRateManager().runsNormally()) {
            HotGround.tick(level);
        }
    }
}
