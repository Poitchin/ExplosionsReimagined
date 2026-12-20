package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.Debris;
import com.github.poitchin.explosionsreimagined.client.Flash;
import com.github.poitchin.explosionsreimagined.client.Ripple;
import com.github.poitchin.explosionsreimagined.client.Shockwave;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin {
    /** Draws flashes, shockwaves, ripples and flying debris along with the particles, the same way on both loaders. */
    @Inject(method = "extract", at = @At("TAIL"))
    private void explosions_reimagined$debris(ParticlesRenderState particles, Frustum frustum, Camera camera, float partialTick, CallbackInfo ci) {
        Debris.extract(particles, frustum, camera, partialTick);
        Shockwave.extract(particles, camera, partialTick);
        Ripple.extract(particles, camera, partialTick);
        Flash.extract(particles, camera, partialTick);
    }
}
