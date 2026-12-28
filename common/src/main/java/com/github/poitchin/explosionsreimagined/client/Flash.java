package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.mixin.client.RenderPipelinesAccessor;
import com.github.poitchin.explosionsreimagined.mixin.client.RenderTypeAccessor;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/**
 * The instant of a blast: a round glow much wider than the fireball, gone in a few ticks. Light added to the picture, as
 * for lightning, so it fades to nothing at the rim (particles can't: their shader drops faint pixels). Drawn just in
 * front of the eye, at the size it would have out there, so the ground doesn't slice it off; so it is only for blasts
 * in plain sight.
 */
public final class Flash {
    private static final int TICKS = 5;
    /** How far from the eye it is drawn, in blocks: nearer than a wall can get, so a tunnel doesn't slice it either. */
    private static final double IN_FRONT = 0.2;
    private static final int SEGMENTS = 32;
    /** Rings from the middle out, as shares of the size, and how bright each is. */
    private static final float[] RINGS = {0.0F, 0.12F, 0.28F, 0.5F, 0.75F, 1.0F};
    private static final float[] BRIGHTNESS = {1.0F, 0.9F, 0.55F, 0.22F, 0.06F, 0.0F};

    /**
     * Lightning's, except that it leaves the depth buffer alone. The glow sits right in front of the eye, so writing its
     * depth would hide all that is drawn after it: ice, water, clouds.
     */
    public static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelinesAccessor.explosions_reimagined$lightning())
        .withLocation(ExplosionsReimagined.id("pipeline/flash"))
        .withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .build();
    /**
     * For the Improved Transparency option, which sorts see-through things within the range of depths they span. The glow
     * stays out of that range (its first pass never draws): stretched all the way to the eye, it blurs water and ice.
     */
    public static final OitPipelineSet SORTED = OitPipelineSet
        .builder("explosions_reimagined_flash", RenderPipeline.builder(RenderPipelinesAccessor.explosions_reimagined$lightning()).withShaderDefine("OIT_ADDITIVE"))
        .withDepthBoundsModifier(builder -> builder.withDepthStencilState(new DepthStencilState(CompareOp.NEVER_PASS, false)))
        .build();
    private static final RenderType TYPE = RenderTypeAccessor.explosions_reimagined$create("explosions_reimagined_flash",
        RenderSetup.builder(PIPELINE).setOitPipelines(SORTED).createRenderSetup());

    private static final class Glow {
        final Vec3 center;
        final float size;
        final int color;
        final int ticks;
        int age;

        Glow(Vec3 center, float size, int color, int ticks) {
            this.center = center;
            this.size = size;
            this.color = color;
            this.ticks = ticks;
        }
    }

    /**
     * What a colour adds to the picture at some strength: the colour at its brightest, with how dark it is taken off the
     * strength instead. Added up it is the same light, but shader packs know a lightning bolt by its dim colour and paint
     * it solid, so a dim flash under water would be a pale disc.
     */
    record Light(float red, float green, float blue, float strength) {
        static Light of(int color, float strength) {
            int red = color >> 16 & 0xFF;
            int green = color >> 8 & 0xFF;
            int blue = color & 0xFF;
            float brightest = Math.max(Math.max(red, green), Math.max(blue, 1));
            return new Light(red / brightest, green / brightest, blue / brightest, strength * brightest / 255.0F);
        }
    }

    private static final List<Glow> GLOWS = new ArrayList<>();

    private Flash() {
    }

    static void clear() {
        GLOWS.clear();
    }

    static void add(Vec3 center, float size, int color) {
        add(center, size, color, TICKS);
    }

    static void add(Vec3 center, float size, int color, int ticks) {
        GLOWS.add(new Glow(center, size, color, Math.max(ticks, 1)));
    }

    static void tick() {
        for (Iterator<Glow> it = GLOWS.iterator(); it.hasNext(); ) {
            Glow glow = it.next();
            if (++glow.age >= glow.ticks) {
                it.remove();
            }
        }
    }

    /** Has something drawn after ice and water, so that it shows on them too, and not before, as is usual. */
    static void submitAfterTerrain(SubmitNodeCollector collector, PoseStack pose, RenderType type, SubmitNodeCollector.CustomGeometryRenderer what) {
        if (collector.order(0) instanceof SubmitNodeCollection submits) {
            submits.afterTerrain.submit(new CustomFeatureRenderer.Submit(pose.last().copy(), type, what));
        } else {
            collector.submitCustomGeometry(pose, type, what);
        }
    }

    /** What to draw of one glow this frame, relative to the camera. */
    private record Drawn(float x, float y, float z, float size, float strength, int color, Quaternionf facing) {
    }

    private record State(List<Drawn> glows) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            PoseStack pose = new PoseStack();
            for (Drawn glow : this.glows) {
                pose.pushPose();
                pose.translate(glow.x, glow.y, glow.z);
                pose.rotate(glow.facing);
                pose.scale(glow.size, glow.size, glow.size);
                SubmitNodeCollector.CustomGeometryRenderer disc = (last, buffer) -> disc(last, buffer, Light.of(glow.color, glow.strength));
                submitAfterTerrain(collector, pose, TYPE, disc);
                pose.popPose();
            }
        }

        private static void disc(PoseStack.Pose pose, VertexConsumer buffer, Light light) {
            for (int ring = 0; ring < RINGS.length - 1; ring++) {
                for (int i = 0; i < SEGMENTS; i++) {
                    float from = Mth.TWO_PI * i / SEGMENTS;
                    float to = Mth.TWO_PI * (i + 1) / SEGMENTS;
                    vertex(pose, buffer, from, ring, light);
                    vertex(pose, buffer, from, ring + 1, light);
                    vertex(pose, buffer, to, ring + 1, light);
                    vertex(pose, buffer, to, ring, light);
                }
            }
        }

        private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, float angle, int ring, Light light) {
            buffer.addVertex(pose.pose(), Mth.cos(angle) * RINGS[ring], Mth.sin(angle) * RINGS[ring], 0.0F)
                .setColor(light.red, light.green, light.blue, BRIGHTNESS[ring] * light.strength);
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Camera camera, float partialTick) {
        if (GLOWS.isEmpty()) {
            return;
        }
        Vec3 eye = camera.position();
        List<Drawn> drawn = new ArrayList<>(GLOWS.size());
        for (Glow glow : GLOWS) {
            Vec3 way = glow.center.subtract(eye);
            float nearer = (float) Math.min(IN_FRONT / Math.max(way.length(), 0.01), 1.0);
            float left = Math.clamp(1.0F - (glow.age + partialTick) / glow.ticks, 0.0F, 1.0F);
            drawn.add(new Drawn((float) way.x * nearer, (float) way.y * nearer, (float) way.z * nearer, glow.size * nearer, left * left, glow.color,
                new Quaternionf(camera.rotation())));
        }
        particles.add(new State(drawn));
    }
}
