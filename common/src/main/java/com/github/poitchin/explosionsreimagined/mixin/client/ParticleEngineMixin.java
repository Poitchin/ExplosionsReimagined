package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.Debris;
import com.github.poitchin.explosionsreimagined.client.Flash;
import com.github.poitchin.explosionsreimagined.client.ParticleEngineNow;
import com.github.poitchin.explosionsreimagined.client.Ripple;
import com.github.poitchin.explosionsreimagined.client.Scorch;
import com.github.poitchin.explosionsreimagined.client.Shockwave;
import com.github.poitchin.explosionsreimagined.client.Swell;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.core.particles.ParticleLimit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineMixin implements ParticleEngineNow {
    @Shadow
    @Final
    private Map<ParticleRenderType, ParticleGroup<?>> particles;

    @Shadow
    private ParticleGroup<?> createParticleGroup(ParticleRenderType type) {
        throw new AssertionError();
    }

    @Shadow
    private boolean hasSpaceInParticleLimit(ParticleLimit limit) {
        throw new AssertionError();
    }

    @Shadow
    protected abstract void updateCount(ParticleLimit limit, int change);

    @Override
    public void explosions_reimagined$addNow(Particle particle) {
        ParticleLimit limit = particle.getParticleLimit().orElse(null);
        if ((limit == null || this.hasSpaceInParticleLimit(limit))
            && this.particles.computeIfAbsent(particle.getGroup(), this::createParticleGroup).add(particle) && limit != null) {
            this.updateCount(limit, 1);
        }
    }

    /** Draws soot, flashes, shockwaves, swelling water, ripples and flying debris along with the particles, the same way on both loaders. */
    @Inject(method = "extract", at = @At("TAIL"))
    private void explosions_reimagined$debris(ParticlesRenderState particles, Frustum frustum, Camera camera, float partialTick, CallbackInfo ci) {
        Debris.extract(particles, frustum, camera, partialTick);
        Scorch.extract(particles, frustum, camera, partialTick);
        Shockwave.extract(particles, camera, partialTick);
        Swell.extract(particles, frustum, camera, partialTick);
        Ripple.extract(particles, camera, partialTick);
        Flash.extract(particles, camera, partialTick);
    }
}
