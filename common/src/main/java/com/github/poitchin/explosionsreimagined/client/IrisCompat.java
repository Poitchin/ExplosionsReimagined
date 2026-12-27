package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;

/**
 * Iris draws only what a shader pack has a program for, and leaves out the rest without a word. Gives the flash and the
 * shockwave the program it draws lightning with, as they are light too and built like it. Scorched ground gets the one for
 * see-through parts of entities, which lights it like the ground it lies on, and its embers the one for the eyes of spiders,
 * which glow in the dark. Its public API has no such programs (its plain one shades the flash as a lit surface: a dull disc
 * with spikes), so this reaches into Iris by name. If a later Iris moves them, they go undrawn with a shader pack on, as
 * before, rather than drawn wrong.
 */
final class IrisCompat {
    private static final String PIPELINES = "net.irisshaders.iris.pipeline.IrisPipelines";
    private static final String KEYS = "net.irisshaders.iris.pipeline.programs.ShaderKey";
    private static final String API = "net.irisshaders.iris.api.v0.IrisApi";
    private static BooleanSupplier packOn = () -> false;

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
            // Only the main pass: a shadow program would have the shell cast a shadow.
            Method assign = pipelines.getMethod("assignPipeline", RenderPipeline.class, keys);
            Object light = keys.getField("LIGHTNING").get(null);
            assign.invoke(null, Flash.PIPELINE, light);
            assign.invoke(null, Shockwave.PIPELINE, light);
            assign.invoke(null, ScorchRenderer.PACK_SOOT, keys.getField("ENTITIES_TRANSLUCENT").get(null));
            assign.invoke(null, ScorchRenderer.PACK_EMBERS, keys.getField("ENTITIES_EYES_TRANS").get(null));
            packOn = packCheck();
            ExplosionsReimagined.LOG.info("Iris draws the flash and the shockwave as it draws lightning, and scorched ground as it draws entities");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            ExplosionsReimagined.LOG.warn("Couldn't tell Iris how to draw all of the explosions: with a shader pack on, some of it won't show", e);
        }
    }

    private static BooleanSupplier packCheck() throws ReflectiveOperationException {
        Class<?> api = Class.forName(API);
        Object iris = api.getMethod("getInstance").invoke(null);
        Method inUse = api.getMethod("isShaderPackInUse");
        return () -> {
            try {
                return (boolean) inUse.invoke(iris);
            } catch (IllegalAccessException | InvocationTargetException e) {
                return false;
            }
        };
    }

    /** Whether a shader pack is on, whose programs draw the scorched ground. */
    static boolean drawsScorch() {
        return packOn.getAsBoolean();
    }
}
