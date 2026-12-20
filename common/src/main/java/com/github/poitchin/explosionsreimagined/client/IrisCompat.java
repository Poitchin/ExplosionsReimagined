package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.List;

/**
 * Iris draws only what a shader pack has a program for, and leaves out the rest without a word. Gives the flash and the
 * shockwave the program it draws lightning with, as they are light too and built like it. Its public API has no such
 * program (its plain one shades them as a lit surface: a dull disc with spikes), so this reaches into Iris by name. If a
 * later Iris moves it, they go undrawn with a shader pack on, as before, rather than drawn wrong.
 */
final class IrisCompat {
    private static final String PIPELINES = "net.irisshaders.iris.pipeline.IrisPipelines";
    private static final String KEYS = "net.irisshaders.iris.pipeline.programs.ShaderKey";
    private static final String AS = "LIGHTNING";

    private IrisCompat() {
    }

    static void init() {
        Class<?> pipelines;
        try {
            pipelines = Class.forName(PIPELINES);
        } catch (ClassNotFoundException absent) {
            return;
        }
        try {
            Class<?> keys = Class.forName(KEYS);
            Object key = keys.getField(AS).get(null);
            // Only the main pass: lightning's shadow program would have the shell cast a shadow.
            var assign = pipelines.getMethod("assignPipeline", RenderPipeline.class, keys);
            for (RenderPipeline pipeline : List.of(Flash.PIPELINE, Shockwave.PIPELINE)) {
                assign.invoke(null, pipeline, key);
            }
            ExplosionsReimagined.LOG.info("Iris draws the flash and the shockwave as it draws lightning");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            ExplosionsReimagined.LOG.warn("Couldn't tell Iris how to draw the flash and the shockwave: with a shader pack on, they won't show", e);
        }
    }
}
