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
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

/**
 * The front of a blast: a shell of squeezed, misty air racing outward, seen mostly at its edge, where one looks along it.
 * Where it sweeps the ground it kicks up a line of dust.
 */
public final class Shockwave {
    private static final int TICKS = 9;
    /** More at once can't be told apart, and each is a lot to draw. */
    private static final int MAX_SHELLS = 3;
    private static final int AROUND = 64;
    /** Full sphere latitude steps; dry shells start just below level, wet shells use the whole sphere. */
    private static final int UP = 40;
    private static final int DRY_START = 15;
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

    private static final class Shell {
        final Vec3 center;
        final float reach;
        final float strength;
        final double ground;
        final int dust;
        final float dustAmount;
        final int color;
        /** Under water: the top of it, where it stops (the {@link Ripple} goes on along it); NaN in the air. */
        final double ceiling;
        final int ticks;
        int age;

        Shell(Vec3 center, float reach, float strength, double ground, int dust, float dustAmount, int color, double ceiling) {
            this.center = center;
            this.reach = reach;
            this.strength = strength;
            this.ground = ground;
            this.dust = dust;
            this.dustAmount = dustAmount;
            this.color = color;
            this.ceiling = ceiling;
            this.ticks = Double.isNaN(ceiling) ? TICKS : Math.max(TICKS / 2, 4);
        }

        boolean wet() {
            return !Double.isNaN(this.ceiling);
        }

        /** Fast at first, then slowing; in water it runs faster and finishes sooner. */
        float size(float age) {
            float left = 1.0F - Math.min(age / this.ticks, 1.0F);
            return this.reach * (1.0F - left * left);
        }
    }

    private static final List<Shell> SHELLS = new ArrayList<>();

    private Shockwave() {
    }

    static void clear() {
        SHELLS.clear();
    }

    /** @param dustAmount how much dust it raises, 0 for none (there is no ground, or particles are turned down) */
    static void add(ClientLevel level, Boom boom, float strength, float dustAmount) {
        if (SHELLS.size() < MAX_SHELLS) {
            // Mist has no light of its own: in the dark there is only the blast's to see it by.
            float light = level.getMaxLocalRawBrightness(BlockPos.containing(boom.center()).above()) / 15.0F;
            strength *= 0.35F + 0.65F * light;
            BlastProfile.Wave look = boom.profile().shockwave();
            strength *= look.strength();
            Ground ground = boom.ground();
            float reach = boom.radius() * 5.5F * look.reach();
            int color = look.color();
            int dust = ground == null ? 0 : ground.color();
            Water water = boom.water();
            double ceiling = Double.NaN;
            if (water != null && water.under() > 0.5F) {
                // A shell of water squeezed, seen only from inside the water, stopping at the surface.
                ceiling = water.surface();
                strength *= 0.85F;
                reach *= 0.75F;
                color = BlastEffects.mix(color, 0xA8E6FF, 0.45F);
            } else if (water != null) {
                strength *= 1.0F - water.under();
            }
            SHELLS.add(new Shell(boom.center(), reach, strength, ground == null ? 0.0 : ground.y(), dust, ground == null ? 0.0F : dustAmount, color, ceiling));
        }
    }

    /** A chain's own, which comes before those of its blasts. */
    static void surge(ClientLevel level, Boom boom, float dustAmount) {
        if (SHELLS.size() >= MAX_SHELLS) {
            SHELLS.removeFirst();
        }
        add(level, boom, 1.3F, dustAmount);
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        for (Iterator<Shell> it = SHELLS.iterator(); it.hasNext(); ) {
            Shell shell = it.next();
            if (++shell.age >= shell.ticks) {
                it.remove();
            } else if (!shell.wet()) {
                kickDust(minecraft, level, shell);
            }
        }
    }

    private static void kickDust(Minecraft minecraft, ClientLevel level, Shell shell) {
        RandomSource random = level.getRandom();
        float size = shell.size(shell.age);
        float fading = 1.0F - (float) shell.age / shell.ticks;
        int light = BlastEffects.mix(shell.dust, 0xFFFFFF, 0.35F);
        // Of a small blast, less and smaller.
        float small = Math.min(shell.reach / 22.0F, 1.0F);
        int number = (int) (26.0F * small * shell.dustAmount * (0.4F + 0.6F * fading));
        for (int i = 0; i < number; i++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double x = shell.center.x + Math.cos(angle) * size;
            double z = shell.center.z + Math.sin(angle) * size;
            double y = surface(level, x, shell.ground, z);
            if (!Double.isNaN(y)) {
                minecraft.particleEngine.add(new PuffParticle(level, x, y + 0.1, z, Math.cos(angle) * 0.22 * fading, 0.03 + random.nextDouble() * 0.05,
                    Math.sin(angle) * 0.22 * fading, 7 + random.nextInt(9), 0.12F * Mth.sqrt(small), (0.28F + 0.3F * fading) * Mth.sqrt(small), 0.2F, 0.86, 0.0, light));
            }
        }
    }

    /** The top of dry ground within a few blocks of {@code near}, or NaN if submerged or missing. */
    private static double surface(ClientLevel level, double x, double near, double z) {
        for (double y = Math.floor(near) + 2.5; y > near - 4.0; y -= 1.0) {
            if (Solids.at(level, x, y, z)) {
                double top = Math.floor(y) + 1.0;
                if (level.getFluidState(BlockPos.containing(x, top + 0.1, z)).is(FluidTags.WATER)) {
                    return Double.NaN;
                }
                return top;
            }
        }
        return Double.NaN;
    }

    /** What to draw of one shell this frame, relative to the camera. */
    /** @param ceiling how far over its middle it stops, or NaN */
    private record Drawn(Vec3 center, float size, float strength, int color, double ceiling) {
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
            boolean wet = !Double.isNaN(shell.ceiling);
            for (int up = wet ? 0 : DRY_START; up < UP; up++) {
                if (wet && UNIT_Y[up * AROUND] * size > shell.ceiling) {
                    break;
                }
                int lowRow = up * AROUND;
                int highRow = (up + 1) * AROUND;
                for (int i = 0; i < AROUND; i++) {
                    int next = i + 1 == AROUND ? 0 : i + 1;
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, lowRow + i, wet);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, highRow + i, wet);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, highRow + next, wet);
                    vertex(pose, buffer, cx, cy, cz, size, strength, red, green, blue, lowRow + next, wet);
                }
            }
        }

        private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, double cx, double cy, double cz, float size, float strength,
            float red, float green, float blue, int index, boolean wet) {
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
            // In air: thickest along the ground, thinning overhead. Under water: even all round the sphere.
            float low = wet ? 0.75F : 1.0F - 0.75F * Math.max(oy, 0.0F);
            buffer.addVertex(pose.pose(), (float) ax, (float) ay, (float) az)
                .setColor(red, green, blue, Math.min((0.02F + 0.4F * edge) * low * strength, 1.0F));
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Camera camera, float partialTick) {
        if (SHELLS.isEmpty()) {
            return;
        }
        Vec3 eye = camera.position();
        // One under water is seen only from in it: from above, through the surface, it would look like a dome over the
        // water. There the ripple shows it.
        boolean inWater = camera.getFluidInCamera() == FogType.WATER;
        List<Drawn> drawn = new ArrayList<>(SHELLS.size());
        for (Shell shell : SHELLS) {
            if (shell.wet() && !inWater) {
                continue;
            }
            float age = shell.age + partialTick;
            float left = Math.clamp(1.0F - age / shell.ticks, 0.0F, 1.0F);
            drawn.add(new Drawn(shell.center.subtract(eye), shell.size(age), shell.strength * Mth.sqrt(left) * left, shell.color,
                shell.wet() ? shell.ceiling - shell.center.y : Double.NaN));
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn));
        }
    }
}
