package com.github.poitchin.explosionsreimagined.mixin.client;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.RenderPipelines;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderPipelines.class)
public interface RenderPipelinesAccessor {
    @Accessor("LIGHTNING_SNIPPET")
    static RenderPipeline.Snippet explosions_reimagined$lightning() {
        throw new AssertionError();
    }

    @Accessor("BLOCK_SNIPPET")
    static RenderPipeline.Snippet explosions_reimagined$block() {
        throw new AssertionError();
    }
}
