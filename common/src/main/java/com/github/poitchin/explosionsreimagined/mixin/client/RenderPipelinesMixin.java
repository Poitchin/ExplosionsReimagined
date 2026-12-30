package com.github.poitchin.explosionsreimagined.mixin.client;

import com.github.poitchin.explosionsreimagined.client.Flash;
import com.github.poitchin.explosionsreimagined.client.ScorchRenderer;
import com.github.poitchin.explosionsreimagined.client.Shockwave;
import com.github.poitchin.explosionsreimagined.client.Swell;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderPipelines.class)
public abstract class RenderPipelinesMixin {
    /** Has our pipelines compiled with the game's own, not in the middle of the first blast. */
    @ModifyReturnValue(method = "optionalPipelines", at = @At("RETURN"))
    private static List<RenderPipeline> explosions_reimagined$pipelines(List<RenderPipeline> pipelines) {
        List<RenderPipeline> all = new ArrayList<>(pipelines);
        all.add(Flash.PIPELINE);
        all.add(Swell.Look.PIPELINE);
        all.add(Shockwave.PIPELINE);
        all.addAll(List.of(ScorchRenderer.PIPELINE, ScorchRenderer.PACK_SOOT, ScorchRenderer.PACK_EMBERS, ScorchRenderer.PAINT_SOOT, ScorchRenderer.PAINT_EMBERS));
        for (OitPipelineSet sorted : List.of(Flash.SORTED, Shockwave.SORTED, ScorchRenderer.SORTED)) {
            all.add(sorted.depthBoundsPipeline());
            all.add(sorted.transmittancePipeline());
            all.add(sorted.accumulatePipeline());
        }
        return List.copyOf(all);
    }
}
