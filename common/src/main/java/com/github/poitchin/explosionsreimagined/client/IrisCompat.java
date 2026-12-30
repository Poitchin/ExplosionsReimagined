package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.BooleanSupplier;
import net.minecraft.world.level.block.Blocks;
import org.jspecify.annotations.Nullable;

/**
 * Iris draws only what a shader pack has a program for, and leaves out the rest without a word. Gives the flash and the
 * shockwave the program it draws lightning with, as they are light too and built like it. Scorched ground gets the one for
 * see-through parts of entities, which lights it like the ground it lies on, and its embers the one for the eyes of spiders,
 * which glow in the dark. Swelling water gets the one for water, and is marked as water for it. Its public API has no such
 * programs (its plain one shades the flash as a lit surface: a dull disc with spikes), so this reaches into Iris by name. If
 * a later Iris moves them, they go undrawn with a shader pack on, as before, rather than drawn wrong.
 */
final class IrisCompat {
    private static final String PIPELINES = "net.irisshaders.iris.pipeline.IrisPipelines";
    private static final String KEYS = "net.irisshaders.iris.pipeline.programs.ShaderKey";
    private static final String API = "net.irisshaders.iris.api.v0.IrisApi";
    private static final String SETTINGS = "net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings";
    private static final String MARKED = "net.irisshaders.iris.vertices.BlockSensitiveBufferBuilder";
    private static BooleanSupplier packOn = () -> false;
    private static @Nullable WaterMark waterMark;

    /** What Iris goes by to put the number of a block, by which packs know it, with each of its corners. */
    private record WaterMark(Object settings, Method numbers, Class<?> marked, Method begin, Method end) {
    }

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
            assign.invoke(null, Swell.Look.PIPELINE, keys.getField("TERRAIN_TRANSLUCENT").get(null));
            waterMark = waterMark();
            ExplosionsReimagined.LOG.info("Iris draws the flash and the shockwave as it draws lightning, scorched ground as it draws entities and swelling water as water");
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

    private static WaterMark waterMark() throws ReflectiveOperationException {
        Class<?> settings = Class.forName(SETTINGS);
        Class<?> marked = Class.forName(MARKED);
        return new WaterMark(settings.getField("INSTANCE").get(null), settings.getMethod("getBlockStateIds"), marked,
            marked.getMethod("beginBlock", int.class, byte.class, byte.class, int.class, int.class, int.class), marked.getMethod("endBlock"));
    }

    /** Whether a shader pack is on. */
    static boolean packOn() {
        return packOn.getAsBoolean();
    }

    /**
     * Has a shader pack take what comes next for water, until {@link #endWater}. False if there is a pack on that can't be
     * told: it would draw it as coloured glass, so then it is better left out.
     */
    static boolean beginWater(VertexConsumer buffer) {
        if (!packOn()) {
            return true;
        }
        WaterMark mark = waterMark;
        if (mark == null || !mark.marked.isInstance(buffer)) {
            return false;
        }
        try {
            if (!(mark.numbers.invoke(mark.settings) instanceof Object2IntMap<?> numbers)) {
                return false;
            }
            // 1 is for fluids; then how much light it gives, and where in its chunk it is.
            mark.begin.invoke(buffer, numbers.getInt(Blocks.WATER.defaultBlockState()), (byte) 1, (byte) 0, 0, 0, 0);
            return true;
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException e) {
            unmarked(e);
            return false;
        }
    }

    static void endWater(VertexConsumer buffer) {
        WaterMark mark = waterMark;
        if (!packOn() || mark == null || !mark.marked.isInstance(buffer)) {
            return;
        }
        try {
            mark.end.invoke(buffer);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException e) {
            unmarked(e);
        }
    }

    private static void unmarked(Exception e) {
        waterMark = null;
        ExplosionsReimagined.LOG.warn("Couldn't tell Iris that swelling water is water: with a shader pack on, it won't show", e);
    }

    /** Whether a shader pack is on, whose programs draw the scorched ground. */
    static boolean drawsScorch() {
        return packOn();
    }
}
