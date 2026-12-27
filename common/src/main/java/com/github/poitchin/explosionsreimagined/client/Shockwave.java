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
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/**
 * The front of a blast: a shell of squeezed, misty air racing outward, seen mostly at its edge, where one looks along it.
 */
public final class Shockwave {
    /** More at once can't be told apart, and each is a lot to draw. */
    private static final int MAX_SHELLS = 4;
    private static final int AROUND = 64;
    /** Full sphere latitude steps; dry shells on the ground start just below level, condensation domes right on the water, wet shells full sphere. */
    private static final int UP = 40;
    private static final int DRY_START = 15;
    private static final int DOME_START = UP / 2;
    private static final float[] UNIT_X = new float[(UP + 1) * AROUND];
    private static final float[] UNIT_Y = new float[(UP + 1) * AROUND];
    private static final float[] UNIT_Z = new float[(UP + 1) * AROUND];

    static {
        for (int up = 0; up <= UP; up++) {
            double pitch = Mth.lerp((double) up / UP, -Math.PI / 2.0, Math.PI / 2.0);
            float cosPitch = (float) Math.cos(pitch);
            float sinPitch = (float) Math.sin(pitch);
            int row = up * AROUND;
            for (int i = 0; i < AROUND; i++) {
                double around = Math.PI * 2.0 * i / AROUND;
                UNIT_X[row + i] = (float) Math.cos(around) * cosPitch;
                UNIT_Y[row + i] = sinPitch;
                UNIT_Z[row + i] = (float) Math.sin(around) * cosPitch;
            }
        }
    }

    /** Like the flash's, it leaves the depth buffer alone, so as not to hide water and ice behind it. */
    public static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelinesAccessor.explosions_reimagined$lightning())
        .withLocation(ExplosionsReimagined.id("pipeline/shockwave"))
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withCull(false)
        .build();
    /**
     * For the Improved Transparency option. As with the flash, only added light and outside the range of depths that are
     * sorted: a shell this wide would stretch that range until the sides of water show through ice.
     */
    public static final OitPipelineSet SORTED = OitPipelineSet
        .builder("explosions_reimagined_shockwave", RenderPipeline.builder(RenderPipelinesAccessor.explosions_reimagined$lightning()).withCull(false).withShaderDefine("OIT_ADDITIVE"))
        .withDepthBoundsModifier(builder -> builder.withDepthStencilState(new DepthStencilState(CompareOp.NEVER_PASS, false)))
        .build();
    static final RenderType TYPE = RenderTypeAccessor.explosions_reimagined$create("explosions_reimagined_shockwave",
        RenderSetup.builder(PIPELINE).setOitPipelines(SORTED).createRenderSetup());

    private enum Kind {
        DRY, WET, DOME
    }

    private static final class Shell {
        final Kind kind;
        final Vec3 center;
        final float reach;
        final float strength;
        final int color;
        /** Under water: the top of it, where it stops (the {@link Ripple} goes on along it); NaN otherwise. */
        final double ceiling;
        /** How much of a part the ground has in it, 0..1: up in the air it goes out evenly all round. */
        final float nearGround;
        final int ticks;
        int wait;
        int age;

        Shell(Kind kind, Vec3 center, float reach, float strength, int color, double ceiling, float nearGround, int wait) {
            this.kind = kind;
            this.center = center;
            this.reach = reach;
            this.strength = strength;
            this.color = color;
            this.ceiling = ceiling;
            this.nearGround = nearGround;
            this.wait = wait;
            int dry = GroundDust.duration(reach);
            this.ticks = kind == Kind.WET ? Math.max(dry / 2, 4) : dry;
        }

        /** Fast at first, then slowing; in water it runs faster and finishes sooner. */
        float size(float age) {
            return GroundDust.radiusAt(this.reach, age, this.ticks);
        }
    }

    /** How much stronger the wave of something huge is. */
    static final float SURGE = 1.55F;
    private static final List<Shell> SHELLS = new ArrayList<>();

    private Shockwave() {
    }

    static void clear() {
        SHELLS.clear();
    }

    static void add(ClientLevel level, Boom boom, float strength) {
        if (SHELLS.size() < MAX_SHELLS) {
            // Mist has no light of its own: in the dark there is only the blast's to see it by.
            float light = level.getMaxLocalRawBrightness(BlockPos.containing(boom.center()).above()) / 15.0F;
            strength *= 0.35F + 0.65F * light;
            BlastProfile.Wave look = boom.profile().shockwave();
            strength *= look.strength();
            float reach = GroundDust.waveReach(boom);
            int color = look.color();
            Water water = boom.water();
            Kind kind = Kind.DRY;
            double ceiling = Double.NaN;
            if (water != null && water.under() > 0.5F) {
                // A shell of water squeezed, seen only from inside the water, stopping at the surface.
                kind = Kind.WET;
                ceiling = water.surface();
                strength *= 0.85F;
                reach *= 0.75F;
                color = BlastEffects.mix(color, 0xA8E6FF, 0.45F);
            } else if (water != null) {
                strength *= 1.0F - water.under();
            }
            SHELLS.add(new Shell(kind, boom.center(), reach, strength, color, ceiling, boom.nearGround(), 0));
        }
    }

    /** A chain's own, which comes before those of its blasts. */
    static void surge(ClientLevel level, Boom boom) {
        if (SHELLS.size() >= MAX_SHELLS) {
            SHELLS.removeFirst();
        }
        add(level, boom, SURGE);
    }

    /**
     * An above-water condensation shockwave dome (Wilson-cloud style) bursting off the surface when a huge shallow
     * underwater blast hits the air. Seen only from above the water, sitting cleanly on the surface.
     */
    static void condensation(ClientLevel level, Boom boom) {
        Water water = boom.water();
        if (water == null || water.capped()) {
            return;
        }
        if (SHELLS.size() >= MAX_SHELLS) {
            SHELLS.removeFirst();
        }
        Vec3 at = new Vec3(boom.center().x, water.surface() + 0.08, boom.center().z);
        float light = level.getMaxLocalRawBrightness(BlockPos.containing(at.x, at.y + 0.5, at.z)) / 15.0F;
        BlastProfile.Wave look = boom.profile().shockwave();
        float shallow = Math.clamp(1.0F - water.depth() / (boom.radius() * 2.0F), 0.35F, 1.0F);
        float strength = 1.4F * (0.35F + 0.65F * light) * look.strength() * shallow;
        float reach = Math.min(boom.radius() * 4.5F * look.reach(), 96.0F);
        int color = BlastEffects.mix(look.color(), 0xEEF8FF, 0.65F);
        int wait = Math.round(water.depth() / 8.0F);
        SHELLS.add(new Shell(Kind.DOME, at, reach, strength, color, Double.NaN, 1.0F, wait));
    }

    static void tick() {
        for (Iterator<Shell> it = SHELLS.iterator(); it.hasNext(); ) {
            Shell shell = it.next();
            if (shell.wait > 0) {
                shell.wait--;
            } else if (++shell.age >= shell.ticks) {
                it.remove();
            }
        }
    }

    /**
     * What to draw of one shell this frame, relative to the camera.
     *
     * @param ceiling how far over its middle it stops, or NaN
     */
    private record Drawn(Kind kind, Vec3 center, float size, float strength, int color, double ceiling, float nearGround) {
    }

    private record State(List<Drawn> shells) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            PoseStack pose = new PoseStack();
            for (Drawn shell : this.shells) {
                Flash.submitAfterTerrain(collector, pose, TYPE, (last, buffer) -> sphere(last, buffer, shell));
            }
        }

        private static void sphere(PoseStack.Pose pose, VertexConsumer buffer, Drawn shell) {
            float red = (shell.color >> 16 & 0xFF) / 255.0F;
            float green = (shell.color >> 8 & 0xFF) / 255.0F;
            float blue = (shell.color & 0xFF) / 255.0F;
            double cx = shell.center.x;
            double cy = shell.center.y;
            double cz = shell.center.z;
            float size = shell.size;
            float strength = shell.strength;
            Kind kind = shell.kind;
            int start = switch (kind) {
                case WET -> 0;
                case DOME -> DOME_START;
                case DRY -> shell.nearGround < 1.0F ? 0 : DRY_START;
            };
            for (int up = start; up < UP; up++) {
                if (kind == Kind.WET && UNIT_Y[up * AROUND] * size > shell.ceiling) {
                    break;
                }
                int lowRow = up * AROUND;
                int highRow = (up + 1) * AROUND;
                for (int i = 0; i < AROUND; i++) {
                    int next = i + 1 == AROUND ? 0 : i + 1;
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, lowRow + i, kind, shell.nearGround);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, highRow + i, kind, shell.nearGround);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, highRow + next, kind, shell.nearGround);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, lowRow + next, kind, shell.nearGround);
                }
            }
        }

        private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, double cx, double cy, double cz, float size, float strength,
            float red, float green, float blue, int index, Kind kind, float nearGround) {
            float ox = UNIT_X[index];
            float oy = UNIT_Y[index];
            float oz = UNIT_Z[index];
            double ax = cx + ox * size;
            double ay = cy + oy * size;
            double az = cz + oz * size;
            double length = Math.sqrt(ax * ax + ay * ay + az * az);
            double facing = length > 1.0E-6 ? Math.abs((ax * ox + ay * oy + az * oz) / length) : 0.0;
            double inv = 1.0 - facing;
            double inv2 = inv * inv;
            float edge = (float) (inv2 * inv2);
            // In air: thickest along the ground, thinning overhead, but nearly even all round high above it. Condensation dome: misty across the roof too. Under water: even all round.
            float low = switch (kind) {
                case WET -> 0.75F;
                case DOME -> 1.0F - 0.35F * Math.max(oy, 0.0F);
                case DRY -> Falloff.dryLow(oy, nearGround);
            };
            float base = kind == Kind.DOME ? 0.04F : 0.02F;
            buffer.addVertex(pose.pose(), (float) ax, (float) ay, (float) az)
                .setColor(red, green, blue, Math.min((base + 0.42F * edge) * low * strength, 1.0F));
        }
    }

    /** Pure vertical opacity math, kept in a nested holder so unit tests can exercise it without loading render pipelines. */
    static final class Falloff {
        private Falloff() {
        }

        /** Vertical opacity falloff of a dry shockwave shell: smooth across the horizon with no seam in mid-air. */
        static float dryLow(float oy, float nearGround) {
            if (oy >= 0.0F) {
                return 1.0F - Mth.lerp(nearGround, 0.2F, 0.75F) * oy;
            }
            float below = Math.clamp(-oy / 0.38268343F, 0.0F, 1.0F);
            float smooth = below * below * (3.0F - 2.0F * below);
            return Mth.lerp(smooth, 1.0F, 1.0F - nearGround) * (1.0F - 0.2F * (-oy));
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Camera camera, float partialTick) {
        if (SHELLS.isEmpty()) {
            return;
        }
        Vec3 eye = camera.position();
        // Underwater shells are seen only from in the water; condensation domes sit on top and are seen from above.
        boolean inWater = camera.getFluidInCamera() == FogType.WATER;
        List<Drawn> drawn = new ArrayList<>(SHELLS.size());
        for (Shell shell : SHELLS) {
            if (shell.wait > 0 || (shell.kind == Kind.WET && !inWater) || (shell.kind == Kind.DOME && inWater)) {
                continue;
            }
            float age = shell.age + partialTick;
            float left = Math.clamp(1.0F - age / shell.ticks, 0.0F, 1.0F);
            drawn.add(new Drawn(shell.kind, shell.center.subtract(eye), shell.size(age), shell.strength * Mth.sqrt(left) * left, shell.color,
                shell.kind == Kind.WET ? shell.ceiling - shell.center.y : Double.NaN, shell.nearGround));
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn));
        }
    }
}
