package com.github.poitchin.explosionsreimagined.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * A pale ring racing out over the water from a blast under it, the front of the blast showing on the surface. A slower,
 * wider one follows as the plume falls back. Drawn like the shockwave, after the water, as light laid on it.
 */
public final class Ripple {
    private static final int SEGMENTS = 64;
    private static final int MAX_RINGS = 6;
    /** Cap on ring reach so huge blasts don't stall the client tick raymarching hundreds of blocks of water. */
    private static final float MAX_REACH = 100.0F;
    /** Just over the water, so it isn't lost in it. */
    private static final double LIFT = 0.03;

    private static final class Ring {
        final Vec3 center;
        final float reach;
        final float strength;
        final int ticks;
        final int color;
        /** How far out open water goes along each segment direction, so the ring stops at shores and walls. */
        final float[] limit;
        int wait;
        int age;

        Ring(Vec3 center, float reach, float strength, int ticks, int color, float[] limit, int wait) {
            this.center = center;
            this.reach = reach;
            this.strength = strength;
            this.ticks = ticks;
            this.color = color;
            this.limit = limit;
            this.wait = wait;
        }

        /** Fast at first, then slowing. */
        float size(float age) {
            float left = 1.0F - Math.min(age / this.ticks, 1.0F);
            return this.reach * (1.0F - left * left);
        }
    }

    private static final List<Ring> RINGS = new ArrayList<>();

    private Ripple() {
    }

    static void clear() {
        RINGS.clear();
    }

    /**
     * @param at       the middle of it, on the surface
     * @param strength how bright, 0..1
     * @param ticks    how long it runs
     * @param wait     ticks before it starts
     */
    static void add(ClientLevel level, Vec3 at, float reach, float strength, int ticks, int color, int wait) {
        if (strength <= 0.02F || !BoomConfig.get().shockwave) {
            return;
        }
        // Like the shockwave, ripples are lit by the world around them so they don't glow neon-bright at night.
        float light = level.getMaxLocalRawBrightness(BlockPos.containing(at.x, at.y + 0.5, at.z)) / 15.0F;
        strength = Math.min(strength, 1.0F) * (0.28F + 0.72F * light);
        if (strength <= 0.02F) {
            return;
        }
        reach = Math.min(reach, MAX_REACH);
        float step = Math.clamp(reach / 64.0F, 0.75F, 1.0F);
        float[] limit = new float[SEGMENTS];
        for (int i = 0; i < SEGMENTS; i++) {
            float angle = Mth.TWO_PI * i / SEGMENTS;
            float dx = Mth.cos(angle);
            float dz = Mth.sin(angle);
            float far = 0.0F;
            for (float d = 0.5F; d <= reach; d += step) {
                double x = at.x + dx * d;
                double z = at.z + dz * d;
                if (Solids.blocks(level, x, at.y - 0.1, z, Solids.Medium.WATER) || Solids.at(level, x, at.y + 0.1, z)) {
                    break;
                }
                far = d;
            }
            limit[i] = far;
        }
        if (RINGS.size() >= MAX_RINGS) {
            RINGS.removeFirst();
        }
        RINGS.add(new Ring(at.add(0.0, LIFT, 0.0), reach, strength, ticks, color, limit, wait));
    }

    static void tick() {
        for (Iterator<Ring> it = RINGS.iterator(); it.hasNext(); ) {
            Ring ring = it.next();
            if (ring.wait > 0) {
                ring.wait--;
            } else if (++ring.age >= ring.ticks) {
                it.remove();
            }
        }
    }

    private record Drawn(Vec3 center, float size, float width, float strength, int color, float[] limit) {
    }

    private record State(List<Drawn> rings) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            PoseStack pose = new PoseStack();
            for (Drawn ring : this.rings) {
                Flash.submitAfterTerrain(collector, pose, Shockwave.TYPE, (last, buffer) -> ring(last, buffer, ring));
            }
        }

        /** Clear inside and out, brightest in the middle of its width, fading where it meets a bank. */
        private static void ring(PoseStack.Pose pose, VertexConsumer buffer, Drawn ring) {
            float red = (ring.color >> 16 & 0xFF) / 255.0F;
            float green = (ring.color >> 8 & 0xFF) / 255.0F;
            float blue = (ring.color & 0xFF) / 255.0F;
            float inner = Math.max(ring.size - ring.width, 0.0F);
            float outer = ring.size + ring.width * 0.4F;
            for (int i = 0; i < SEGMENTS; i++) {
                int next = i + 1 == SEGMENTS ? 0 : i + 1;
                float limitA = ring.limit[i];
                float limitB = ring.limit[next];
                if (inner >= limitA && inner >= limitB) {
                    continue;
                }
                float from = Mth.TWO_PI * i / SEGMENTS;
                float to = Mth.TWO_PI * (i + 1) / SEGMENTS;
                float inA = Math.min(inner, limitA);
                float midA = Math.min(ring.size, limitA);
                float outA = Math.min(outer, limitA);
                float inB = Math.min(inner, limitB);
                float midB = Math.min(ring.size, limitB);
                float outB = Math.min(outer, limitB);
                float alphaA = ring.strength * Math.clamp((limitA - inner) / Math.max(ring.width, 0.5F), 0.0F, 1.0F);
                float alphaB = ring.strength * Math.clamp((limitB - inner) / Math.max(ring.width, 0.5F), 0.0F, 1.0F);
                // Inner half, fading in toward the front.
                vertex(pose, buffer, ring, from, inA, red, green, blue, 0.0F);
                vertex(pose, buffer, ring, from, midA, red, green, blue, alphaA);
                vertex(pose, buffer, ring, to, midB, red, green, blue, alphaB);
                vertex(pose, buffer, ring, to, inB, red, green, blue, 0.0F);
                // Outer edge, sharp.
                vertex(pose, buffer, ring, from, midA, red, green, blue, alphaA);
                vertex(pose, buffer, ring, from, outA, red, green, blue, 0.0F);
                vertex(pose, buffer, ring, to, outB, red, green, blue, 0.0F);
                vertex(pose, buffer, ring, to, midB, red, green, blue, alphaB);
            }
        }

        private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, Drawn ring, float angle, float out, float red, float green, float blue,
            float alpha) {
            buffer.addVertex(pose.pose(), (float) ring.center.x + Mth.cos(angle) * out, (float) ring.center.y, (float) ring.center.z + Mth.sin(angle) * out)
                .setColor(red, green, blue, alpha);
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Camera camera, float partialTick) {
        if (RINGS.isEmpty()) {
            return;
        }
        Vec3 eye = camera.position();
        List<Drawn> drawn = new ArrayList<>(RINGS.size());
        for (Ring ring : RINGS) {
            if (ring.wait > 0) {
                continue;
            }
            float age = ring.age + partialTick;
            float left = Math.clamp(1.0F - age / ring.ticks, 0.0F, 1.0F);
            float size = ring.size(age);
            drawn.add(new Drawn(ring.center.subtract(eye), size, 0.55F + size * 0.12F, 0.45F * ring.strength * left, ring.color, ring.limit));
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn));
        }
    }
}
