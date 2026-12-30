package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.mixin.client.RenderPipelinesAccessor;
import com.github.poitchin.explosionsreimagined.mixin.client.RenderTypeAccessor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The water itself bulging up over a blast under it, before the plume breaks through. As it sinks back it rolls out over the
 * water as a ring, lower the further it gets. A sheet of the game's own water, sloping from block to block as that does. It is
 * drawn just before the real water and hides what of that is behind it, so it takes the place of the flat surface instead of
 * lying over it.
 */
public final class Swell {
    private static final int MAX_SWELLS = 6;
    /** However big the blast, the water rises no higher and no wider than this, in blocks. */
    static final float MAX_HEIGHT = 3.5F;
    static final float MAX_REACH = 9.0F;
    /** Lower than this it can't be told from flat water. */
    private static final float LOWEST = 0.08F;
    /** How long the bulge takes to sink back, in ticks. */
    private static final int SINK = 11;
    /** How far the ring gets, next to how wide the bulge was, and at most, in blocks. */
    private static final float SPREAD = 4.5F;
    static final float MAX_SPREAD = 20.0F;
    /** How fast it goes, in blocks a tick, and how high it is at first next to the bulge. */
    private static final float SPEED = 0.36F;
    private static final float CREST = 0.7F;
    /** It grows out of the side of the bulge, this far out, over so many ticks. */
    private static final float FROM = 0.4F;
    private static final float GROW = 5.0F;
    /** Its sides are shaded as if they were this much steeper, or its shape wouldn't show: it is the colour of the water round it. */
    private static final float STEEPER = 1.5F;
    /** How pale its top gets, from all the gas in it, and towards what: with white the blue would turn grey. */
    private static final float PALE = 0.3F;
    private static final int GAS = 0x8FD0FF;
    /** It lies this much over the real water, or the two flicker where it runs out flat along the edge. */
    private static final double OVER = 0.002;

    /** Apart from the rest, which the tests use without a game to draw in. */
    public static final class Look {
        /**
         * The game's own for see-through blocks a piston moves, which is all water needs. Only under a name of its own, for
         * {@link IrisCompat}: shader packs draw those blocks in another way than water.
         */
        public static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelinesAccessor.explosions_reimagined$block())
            .withLocation(ExplosionsReimagined.id("pipeline/swell"))
            .withShaderDefine("ALPHA_CUTOUT", 0.1F)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(DepthStencilState.DEFAULT)
            .build();
        private static final RenderType TYPE = RenderTypeAccessor.explosions_reimagined$create("explosions_reimagined_swell",
            RenderSetup.builder(PIPELINE)
                .useLightmap()
                .withTexture("Sampler0", TextureAtlas.LOCATION_BLOCKS, () -> RenderSystem.getSamplerCache()
                    .getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.NEAREST, true))
                .sortOnUpload()
                .setOitPipelines(RenderPipelines.OIT_TRANSLUCENT_BLOCK)
                .createRenderSetup());

        private Look() {
        }
    }

    private static final class Mound {
        final Vec3 center;
        final float reach;
        final float height;
        final int rise;
        /** Its north-west corner. */
        final BlockPos corner;
        /** Blocks along a side; there is one more corner than that. */
        final int wide;
        /** How freely each corner moves: about 1, a little uneven, and 0 all along the edge and by a bank. */
        final float[] free;
        /** The water's colour at each corner: the biome may change on the way. */
        final int[] colors;
        /** How far each corner is from the middle. */
        final float[] away;
        /** How high it lifts each corner this frame, squared. */
        final float[] lifted;
        int wait;
        int age;

        Mound(Vec3 center, float reach, float height, int rise, BlockPos corner, int wide, float[] free, int[] colors, int wait) {
            this.center = center;
            this.reach = reach;
            this.height = height;
            this.rise = rise;
            this.corner = corner;
            this.wide = wide;
            this.free = free;
            this.colors = colors;
            this.away = new float[free.length];
            for (int i = 0; i < free.length; i++) {
                this.away[i] = (float) Math.hypot(corner.getX() + i % (wide + 1) - center.x, corner.getZ() + i / (wide + 1) - center.z);
            }
            this.lifted = new float[free.length];
            this.wait = wait;
        }

        void lift(float partialTick) {
            for (int i = 0; i < this.free.length; i++) {
                if (this.free[i] > 0.0F) {
                    this.lifted[i] = Mth.square(this.free[i] * this.height * shape(this.away[i], this.age + partialTick, this.rise, this.reach));
                }
            }
        }

        /** Whether it lifts any corner of this square now. */
        boolean lifts(int x, int z) {
            int cx = x - this.corner.getX();
            int cz = z - this.corner.getZ();
            if (cx < 0 || cz < 0 || cx >= this.wide || cz >= this.wide) {
                return false;
            }
            int i = cz * (this.wide + 1) + cx;
            int below = i + this.wide + 1;
            return this.lifted[i] > 0.0F || this.lifted[i + 1] > 0.0F || this.lifted[below] > 0.0F || this.lifted[below + 1] > 0.0F;
        }

        /** Whether it lifts the same water. */
        boolean level(Mound other) {
            return Math.abs(this.center.y - other.center.y) < 0.01;
        }
    }

    private static final List<Mound> MOUNDS = new ArrayList<>();

    private Swell() {
    }

    static void clear() {
        MOUNDS.clear();
    }

    /** How high the middle of it gets: less from deeper down, and never more than there is water over the blast to lift. */
    static float height(float radius, float depth, float power) {
        return Math.min(Math.min(radius * (0.1F + 0.36F * power), depth), MAX_HEIGHT);
    }

    /** How far out it goes. */
    static float reach(float radius, float power) {
        return Math.min(radius * (0.6F + 0.2F * power), MAX_REACH);
    }

    /** How much of its height it has, 0..1: pushed up fast and slowing, then falling back. */
    static float lift(float age, int rise) {
        return age < rise ? Mth.sin(Math.max(age, 0.0F) / rise * Mth.HALF_PI) : Mth.cos(Math.min((age - rise) / SINK, 1.0F) * Mth.HALF_PI);
    }

    /** How far out the ring gets. */
    static float spread(float reach) {
        return Math.min(reach * SPREAD, MAX_SPREAD);
    }

    /** How wide the ring is, from its crest to either side. */
    private static float width(float reach) {
        return Math.max(reach * 0.6F, 2.5F);
    }

    /** How many blocks out any water moves: the ring's far side is ahead of its crest. */
    static int out(float reach) {
        return Mth.ceil(spread(reach) + width(reach));
    }

    /** How long all of it takes, in ticks. */
    static int life(float reach, int rise) {
        return rise + Math.max(SINK, Mth.ceil((spread(reach) - reach * FROM) / SPEED));
    }

    /** How high the water is this far from the middle, next to the most it gets there: the bulge, and the ring it sinks into. */
    static float shape(float away, float age, int rise, float reach) {
        float bulge = 1.0F - Mth.square(away / reach);
        float high = bulge > 0.0F ? (float) Math.pow(bulge, 1.3) * lift(age, rise) : 0.0F;
        float since = age - rise;
        if (since > 0.0F) {
            float crest = reach * FROM + SPEED * since;
            float side = 1.0F - Mth.square((away - crest) / width(reach));
            float left = 1.0F - crest / spread(reach);
            if (side > 0.0F && left > 0.0F) {
                high += CREST * Math.min(since / GROW, 1.0F) * left * side * side;
            }
        }
        return Math.min(high, 1.0F);
    }

    /**
     * @param at    the middle of it, on the surface
     * @param power how hard the blast breaks the surface, see {@link Surface#power}
     * @param wait  ticks before it starts
     * @param rise  ticks it takes to get to its highest
     */
    static void add(ClientLevel level, Vec3 at, float radius, float depth, float power, int wait, int rise) {
        float height = height(radius, depth, power);
        float reach = reach(radius, power);
        // Improved Transparency draws all see-through layers there are, so the flat water would show through as a dark patch.
        if (height < LOWEST || Minecraft.getInstance().options.improvedTransparency().get()) {
            return;
        }
        // Where others are lifting the water just now, one more that is no higher adds nothing.
        for (Mound other : MOUNDS) {
            double near = (other.reach + reach) * 0.5;
            if (other.age < other.rise && other.height >= height && other.center.distanceToSqr(at) < near * near) {
                return;
            }
        }
        if (MOUNDS.size() >= MAX_SWELLS) {
            // Only one that has all but run out makes way: the water would drop at once where any other was.
            Mound first = MOUNDS.getFirst();
            if (first.age < life(first.reach, first.rise) * 2 / 3) {
                return;
            }
        }
        int out = out(reach);
        int wide = 2 * out + 1;
        BlockPos corner = BlockPos.containing(at.x, at.y - 0.05, at.z).offset(-out, 0, -out);
        boolean[] open = reached(level, at, corner, wide, reach);
        RandomSource random = level.getRandom();
        float[] free = new float[(wide + 1) * (wide + 1)];
        int[] colors = new int[free.length];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        boolean lifted = false;
        for (int cz = 0; cz <= wide; cz++) {
            for (int cx = 0; cx <= wide; cx++) {
                colors[cz * (wide + 1) + cx] = BiomeColors.getAverageWaterColor(level, pos.setWithOffset(corner, cx, 0, cz)) & 0xFFFFFF;
                if (cx == 0 || cz == 0 || cx == wide || cz == wide) {
                    continue;
                }
                int block = cz * wide + cx;
                if (open[block] && open[block - 1] && open[block - wide] && open[block - wide - 1]) {
                    free[cz * (wide + 1) + cx] = 0.92F + random.nextFloat() * 0.16F;
                    lifted = true;
                }
            }
        }
        if (!lifted) {
            return;
        }
        if (MOUNDS.size() >= MAX_SWELLS) {
            MOUNDS.removeFirst();
        }
        MOUNDS.add(new Mound(at, reach, height, Math.max(rise, 1), corner, wide, free, colors, wait));
    }

    /** Which blocks are open water joined to that over the blast: neither the bulge nor the ring gets past a bank. */
    private static boolean[] reached(ClientLevel level, Vec3 at, BlockPos corner, int wide, float reach) {
        boolean[] wet = new boolean[wide * wide];
        boolean[] open = new boolean[wet.length];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int start = -1;
        double nearest = reach * reach;
        for (int i = 0; i < wet.length; i++) {
            pos.setWithOffset(corner, i % wide, 0, i / wide);
            FluidState fluid = level.getFluidState(pos);
            // Not where the water runs lower than over the blast.
            wet[i] = fluid.is(FluidTags.WATER) && Math.abs(pos.getY() + fluid.getHeight(level, pos) - at.y) < 0.01;
            if (!wet[i]) {
                continue;
            }
            double away = Mth.square(pos.getX() + 0.5 - at.x) + Mth.square(pos.getZ() + 0.5 - at.z);
            if (away < nearest) {
                nearest = away;
                start = i;
            }
            // It goes on under a pier and through its blocks, but only shows beside them.
            open[i] = level.getBlockState(pos).getCollisionShape(level, pos).isEmpty() && level.getBlockState(pos.move(0, 1, 0)).isAir();
        }
        boolean[] joined = joined(wet, wide, start);
        for (int i = 0; i < open.length; i++) {
            open[i] &= joined[i];
        }
        return open;
    }

    /** Which of these blocks can be got to from the one at {@code start}, side by side; none if that is -1. */
    static boolean[] joined(boolean[] wet, int wide, int start) {
        boolean[] joined = new boolean[wet.length];
        if (start < 0) {
            return joined;
        }
        int[] queue = new int[wet.length];
        int end = 0;
        joined[start] = true;
        queue[end++] = start;
        for (int next = 0; next < end; next++) {
            for (Direction way : Direction.Plane.HORIZONTAL) {
                int x = queue[next] % wide + way.getStepX();
                int z = queue[next] / wide + way.getStepZ();
                int i = z * wide + x;
                if (x >= 0 && z >= 0 && x < wide && z < wide && wet[i] && !joined[i]) {
                    joined[i] = true;
                    queue[end++] = i;
                }
            }
        }
        return joined;
    }

    static void tick() {
        for (Iterator<Mound> it = MOUNDS.iterator(); it.hasNext(); ) {
            Mound mound = it.next();
            if (mound.wait > 0) {
                mound.wait--;
            } else if (++mound.age >= life(mound.reach, mound.rise)) {
                it.remove();
            }
        }
    }

    /**
     * What to draw of one mound this frame: its north-west corner relative to the camera, and how high the water is at each
     * corner, with one more all round for the slopes.
     *
     * @param tops   how high the middle of what lifts each corner gets
     * @param before those drawn before it, which have drawn the squares they share with it
     */
    private record Drawn(Mound mound, float x, float y, float z, float[] heights, float[] tops, List<Mound> before, int light) {
        float height(int cx, int cz) {
            return this.heights[this.index(cx, cz)];
        }

        /** Next to the highest it gets, 0..1. */
        float high(int cx, int cz) {
            float height = this.height(cx, cz);
            return height > 0.0F ? Math.min(height / this.tops[this.index(cx, cz)], 1.0F) : 0.0F;
        }

        private int index(int cx, int cz) {
            return (cz + 1) * (this.mound.wide + 3) + cx + 1;
        }

        /** Each square is drawn once, by the first that lifts it. */
        boolean draws(int x, int z) {
            int blockX = this.mound.corner.getX() + x;
            int blockZ = this.mound.corner.getZ() + z;
            if (!this.mound.lifts(blockX, blockZ)) {
                return false;
            }
            for (Mound other : this.before) {
                if (other.lifts(blockX, blockZ)) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Where they meet they make one surface, as waves do, so that no two sheets cut through each other. */
    private static void merge(Mound mound, float[] heights, float[] tops) {
        int side = mound.wide + 3;
        for (Mound other : MOUNDS) {
            if (other.wait > 0 || !other.level(mound)) {
                continue;
            }
            // From its corners to this one's.
            int dx = mound.corner.getX() - 1 - other.corner.getX();
            int dz = mound.corner.getZ() - 1 - other.corner.getZ();
            for (int z = Math.max(0, -dz); z < side && z + dz <= other.wide; z++) {
                for (int x = Math.max(0, -dx); x < side && x + dx <= other.wide; x++) {
                    float lifted = other.lifted[(z + dz) * (other.wide + 1) + x + dx];
                    heights[z * side + x] += lifted;
                    tops[z * side + x] += lifted * other.height;
                }
            }
        }
        for (int i = 0; i < heights.length; i++) {
            if (heights[i] > 0.0F) {
                // By how much each lifts it, so that it goes over from one to the next without a seam.
                tops[i] /= heights[i];
                heights[i] = Math.min(Mth.sqrt(heights[i]), MAX_HEIGHT);
            }
        }
    }

    /**
     * Drawn the way the game draws see-through blocks a piston moves: from the same textures as the real water, but before it.
     * The game's own see-through particles come after the water, and would lie over it as a second, darker layer.
     */
    private record State(List<Drawn> mounds, TextureAtlasSprite water) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            PoseStack pose = new PoseStack();
            for (Drawn drawn : this.mounds) {
                collector.submitCustomGeometry(pose, Look.TYPE, (last, buffer) -> this.sheet(last, buffer, drawn));
            }
        }

        private void sheet(PoseStack.Pose pose, VertexConsumer buffer, Drawn drawn) {
            if (!IrisCompat.beginWater(buffer)) {
                return;
            }
            try {
                this.squares(pose, buffer, drawn);
            } finally {
                IrisCompat.endWater(buffer);
            }
        }

        /** Only their upper side, or its far slope would show through the near one. */
        private void squares(PoseStack.Pose pose, VertexConsumer buffer, Drawn drawn) {
            // Shader packs shade it themselves.
            boolean shaded = !IrisCompat.packOn();
            int wide = drawn.mound.wide;
            for (int z = 0; z < wide; z++) {
                for (int x = 0; x < wide; x++) {
                    if (drawn.height(x, z) + drawn.height(x + 1, z) + drawn.height(x, z + 1) + drawn.height(x + 1, z + 1) < 0.01F || !drawn.draws(x, z)) {
                        continue;
                    }
                    this.vertex(pose, buffer, drawn, x, z, 0, 0, shaded);
                    this.vertex(pose, buffer, drawn, x, z, 0, 1, shaded);
                    this.vertex(pose, buffer, drawn, x, z, 1, 1, shaded);
                    this.vertex(pose, buffer, drawn, x, z, 1, 0, shaded);
                }
            }
        }

        private void vertex(PoseStack.Pose pose, VertexConsumer buffer, Drawn drawn, int x, int z, int right, int down, boolean shaded) {
            int cx = x + right;
            int cz = z + down;
            // Level along its edge, to match the water there.
            boolean edge = drawn.height(cx, cz) <= 0.0F;
            float slopeX = edge ? 0.0F : drawn.height(cx + 1, cz) - drawn.height(cx - 1, cz);
            float slopeZ = edge ? 0.0F : drawn.height(cx, cz + 1) - drawn.height(cx, cz - 1);
            // Between how light the game makes the tops and the sides of blocks, by which way it faces.
            float x2 = Mth.square(slopeX * 0.5F * STEEPER);
            float z2 = Mth.square(slopeZ * 0.5F * STEEPER);
            float shade = shaded ? (1.0F + 0.6F * x2 + 0.8F * z2) / (1.0F + x2 + z2) : 1.0F;
            int color = BlastEffects.mix(drawn.mound.colors[cz * (drawn.mound.wide + 1) + cx], GAS, PALE * drawn.high(cx, cz));
            float level = 1.0F / Mth.sqrt(1.0F + (slopeX * slopeX + slopeZ * slopeZ) * 0.25F);
            // Everything the game writes for its own water, wanted or not: with shaders a corner with less than that is a crash.
            buffer.addVertex(pose.pose(), drawn.x + cx, drawn.y + drawn.height(cx, cz), drawn.z + cz)
                .setColor(ARGB.scaleRGB(0xFF000000 | color, shade))
                .setUv(right == 0 ? this.water.getU0() : this.water.getU1(), down == 0 ? this.water.getV0() : this.water.getV1())
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(drawn.light)
                .setNormal(-slopeX * 0.5F * level, level, -slopeZ * 0.5F * level);
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Frustum frustum, Camera camera, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (MOUNDS.isEmpty() || minecraft.level == null) {
            return;
        }
        Vec3 eye = camera.position();
        List<Drawn> drawn = new ArrayList<>(MOUNDS.size());
        for (Mound mound : MOUNDS) {
            if (mound.wait <= 0) {
                mound.lift(partialTick);
            }
        }
        for (Mound mound : MOUNDS) {
            BlockPos corner = mound.corner;
            double surface = mound.center.y;
            // From below, the real water is in front of it.
            if (mound.wait > 0 || eye.y <= surface || !frustum.isVisible(new AABB(corner.getX(), surface, corner.getZ(), corner.getX() + mound.wide,
                surface + MAX_HEIGHT, corner.getZ() + mound.wide))) {
                continue;
            }
            float[] heights = new float[(mound.wide + 3) * (mound.wide + 3)];
            float[] tops = new float[heights.length];
            merge(mound, heights, tops);
            drawn.add(new Drawn(mound, (float) (corner.getX() - eye.x), (float) (surface + OVER - eye.y), (float) (corner.getZ() - eye.z),
                heights, tops, drawn.stream().map(Drawn::mound).filter(mound::level).toList(), LightCoordsUtil.getLightCoords(minecraft.level, BlockPos.containing(mound.center.add(0.0, 0.5, 0.0)))));
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn,
                minecraft.getModelManager().getFluidStateModelSet().get(Fluids.WATER.defaultFluidState()).stillMaterial().sprite()));
        }
    }
}
