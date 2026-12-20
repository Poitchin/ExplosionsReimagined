package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.BlastClient;
import com.github.poitchin.explosionsreimagined.client.BoomConfigScreen;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.particles.ExplosionParticleInfo;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundGameRuleValuesPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** For ordinary explosions, our effects in place of vanilla's sound and particles. Vanilla still pushes the player. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @WrapOperation(method = "handleExplosion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
    private void explosions_reimagined$sound(ClientLevel level, double x, double y, double z, SoundEvent sound, SoundSource source, float volume, float pitch,
        boolean distanceDelay, Operation<Void> original, @Local(argsOnly = true) ClientboundExplodePacket packet) {
        if (!BlastClient.replaces(packet)) {
            original.call(level, x, y, z, sound, source, volume, pitch, distanceDelay);
        }
    }

    @WrapOperation(method = "handleExplosion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private void explosions_reimagined$particle(ClientLevel level, ParticleOptions particle, double x, double y, double z, double xd, double yd, double zd,
        Operation<Void> original, @Local(argsOnly = true) ClientboundExplodePacket packet) {
        if (BlastClient.replaces(packet)) {
            BlastClient.onVanillaPacket(packet);
        } else {
            original.call(level, particle, x, y, z, xd, yd, zd);
        }
    }

    @WrapOperation(method = "handleExplosion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;trackExplosionEffects(Lnet/minecraft/world/phys/Vec3;FILnet/minecraft/util/random/WeightedList;)V"))
    private void explosions_reimagined$blockParticles(ClientLevel level, Vec3 center, float radius, int blockCount, WeightedList<ExplosionParticleInfo> particles,
        Operation<Void> original, @Local(argsOnly = true) ClientboundExplodePacket packet) {
        if (!BlastClient.replaces(packet)) {
            original.call(level, center, radius, blockCount, particles);
        }
    }

    /** The game only hands the world's rules to its own game rules screen; the settings screen shows ours. */
    @Inject(method = "handleGameRuleValues", at = @At("TAIL"))
    private void explosions_reimagined$gameRules(ClientboundGameRuleValuesPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().gui.screen() instanceof BoomConfigScreen screen) {
            screen.onGameRuleValues(packet.values());
        }
    }
}
