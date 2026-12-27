package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.ScorchRenderer;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.FeatureRendererMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FeatureRenderDispatcher.class)
public abstract class FeatureRenderDispatcherMixin {
    @Shadow
    @Final
    private FeatureRendererMap featureRenderers;

    /** Has the game draw scorched ground along with its own features, the same way on both loaders. */
    @Inject(method = "<init>", at = @At("TAIL"))
    private void explosions_reimagined$scorch(CallbackInfo ci) {
        this.featureRenderers.put(ScorchRenderer.TYPE, new ScorchRenderer());
    }
}
