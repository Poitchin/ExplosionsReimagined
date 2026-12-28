package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Dust flung up off the ground as a blast wave sweeps out across the terrain around an explosion. Driven by the
 * smoke/dust setting rather than the shockwave shell, so it stays synced with the blast front even if the mist shell is
 * turned off.
 */
final class GroundDust {
    static final int TICKS = 9;
    private static final int MAX_WAVES = 4;
    private static final float MAX_REACH = 120.0F;
    private static final double MAX_VIEW = 150.0;
    private static final double MIN_FALLOFF = 0.09;
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private static final class Wave {
        final Vec3 center;
        final float radius;
        /** Matches {@link Shockwave}'s expansion speed so dust lifts right as the blast front passes. */
        final float waveReach;
        /** Distance over which ground dust falls off to nothing. */
        final float dustReach;
        final double ground;
        final float amount;
        final int ticks;
        int age;

        Wave(Vec3 center, float radius, float waveReach, float dustReach, double ground, float amount) {
            this.center = center;
            this.radius = radius;
            this.waveReach = waveReach;
            this.dustReach = dustReach;
            this.ground = ground;
            this.amount = amount;
            this.ticks = duration(waveReach);
        }
    }

    private record SurfaceHit(double top, float looseness, int color) {
    }

    /**
     * A ground-dust puff that begins already frayed rather than as a solid smoke ball, and thins smoothly across its
     * whole lifetime so lifted terrain dust reads as airy wisps rather than solid clumps.
     */
    private static final class DustPuff extends PuffParticle {
        private final int minFrame;
        private final float ageOffset;

        DustPuff(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, int lifetime,
            float startSize, float endSize, float growth, double drag, double gravity, int color, int minFrame, float elapsed) {
            super(level,
                x + xd * elapsed,
                y + (yd - 0.5 * gravity * elapsed) * elapsed,
                z + zd * elapsed,
                xd * Math.pow(drag, elapsed),
                (yd - gravity * elapsed) * Math.pow(drag, elapsed),
                zd * Math.pow(drag, elapsed),
                lifetime, startSize, endSize, growth, drag, -gravity, color);
            this.minFrame = Math.clamp(minFrame, 0, Sprites.FRAMES - 1);
            this.ageOffset = elapsed;
            this.resetSprite();
        }

        @Override
        protected int smokeFrame(float worn) {
            return dustFrame(this.age, this.ageOffset, this.lifetime, this.minFrame);
        }

        @Override
        public float getQuadSize(float partialTick) {
            return super.getQuadSize(partialTick + this.ageOffset - (this.age > 0 ? 1.0F : 0.0F));
        }
    }

    /** Sprite frame for a launched {@link DustPuff}, subtracting the tick {@link BlastEffects#launch} consumed. */
    static int dustFrame(int age, float elapsed, int lifetime, int minFrame) {
        int span = Sprites.FRAMES - minFrame;
        return minFrame + Math.min((int) ((Math.max(age - 1, 0) + elapsed) * span / Math.max(lifetime, 1)), span - 1);
    }

    private static final List<Wave> WAVES = new ArrayList<>();

    private GroundDust() {
    }

    static void clear() {
        WAVES.clear();
    }

    /** Schedules a ground-dust wave for a blast, if it is close enough to dry ground and dust is enabled. */
    static void add(Boom boom, float amount) {
        Wave wave = WAVES.size() < MAX_WAVES ? wave(boom, amount) : null;
        if (wave != null) {
            WAVES.add(wave);
        }
    }

    /** A chain's own ground-dust wave, taking precedence over individual blasts if the queue is full. */
    static void surge(Boom boom, float amount) {
        Wave wave = wave(boom, amount);
        if (wave == null) {
            return;
        }
        if (WAVES.size() >= MAX_WAVES) {
            WAVES.removeFirst();
        }
        WAVES.add(wave);
    }

    /** How many waves are rolling out now. */
    static int count() {
        return WAVES.size();
    }

    private static @Nullable Wave wave(Boom boom, float amount) {
        Ground ground = boom.ground();
        amount *= boom.nearGround();
        if (ground == null || amount <= 0.01F || Water.dry(boom.water()) <= 0.2F) {
            return null;
        }
        float waveReach = waveReach(boom);
        float dustReach = reach(boom.radius(), boom.profile().shockwave().reach());
        if (dustReach <= boom.radius() * 0.9F) {
            return null;
        }
        return new Wave(boom.center(), boom.radius(), waveReach, dustReach, ground.y(), Math.min(amount, 2.0F));
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        if (WAVES.isEmpty()) {
            return;
        }
        Vec3 eye = minecraft.gameRenderer.mainCamera().position();
        for (Iterator<Wave> it = WAVES.iterator(); it.hasNext(); ) {
            Wave wave = it.next();
            if (++wave.age >= wave.ticks) {
                it.remove();
            } else {
                sweep(minecraft.particleEngine, level, eye, wave);
            }
        }
    }

    /** How many ticks a blast front of this reach takes to roll out: {@link #TICKS} for TNT, longer for huge blasts. */
    static int duration(float reach) {
        if (reach <= 22.0F) {
            return TICKS;
        }
        return Math.clamp(Math.round(TICKS * (float) Math.pow(reach / 22.0F, 0.65)), TICKS, 36);
    }

    /** How far out the wave of a blast in the open air goes, in blocks; shared with {@link Shockwave}. */
    static float waveReach(Boom boom) {
        return boom.radius() * 5.5F * boom.profile().shockwave().reach();
    }

    /** Fast at first, then slowing to {@code reach} over {@code ticks}; shared with {@link Shockwave} and {@link Ripple}. */
    static float radiusAt(float reach, float age, int ticks) {
        float left = 1.0F - Math.clamp(age / ticks, 0.0F, 1.0F);
        return reach * (1.0F - left * left);
    }

    /** How far out a blast's ground-dust wave kicks up dust, in blocks. */
    static float reach(float radius, float waveReach) {
        return Math.min(radius * 4.0F * waveReach, MAX_REACH);
    }

    /** How hard the wave still hits the ground at {@code distance} out of {@code reach}, 0..1. */
    static float falloff(float distance, float reach) {
        float left = Math.clamp(1.0F - distance / Math.max(reach, 0.1F), 0.0F, 1.0F);
        return left * (0.35F + 0.65F * left);
    }

    /**
     * How readily a block surface throws up dust when hit by a blast wave.
     *
     * @return 0 for slick surfaces (ice, glass), ~0.55 for hard stone/wood, 1.0 for soil/grass, 1.25 for loose
     *         sand/gravel/snow
     */
    static float looseness(BlockState state) {
        SoundType sound = state.getSoundType();
        if (state.is(BlockTags.ICE) || sound == SoundType.GLASS || sound == SoundType.AMETHYST
            || sound == SoundType.SLIME_BLOCK || sound == SoundType.HONEY_BLOCK) {
            return 0.0F;
        }
        if (state.is(BlockTags.SAND) || state.is(BlockTags.SNOW)
            || sound == SoundType.SAND || sound == SoundType.GRAVEL || sound == SoundType.SNOW
            || sound == SoundType.POWDER_SNOW || sound == SoundType.SOUL_SAND || sound == SoundType.SOUL_SOIL
            || sound == SoundType.SUSPICIOUS_SAND || sound == SoundType.SUSPICIOUS_GRAVEL) {
            return 1.25F;
        }
        if (state.is(BlockTags.DIRT) || sound == SoundType.GRASS || sound == SoundType.ROOTED_DIRT
            || sound == SoundType.MUD || sound == SoundType.MUDDY_MANGROVE_ROOTS
            || sound == SoundType.MOSS || sound == SoundType.NYLIUM) {
            return 1.0F;
        }
        return 0.55F;
    }

    /** Airborne dust colour for a surface block, keeping snow bright and pulling green grass toward earth. */
    static int dustColor(int mapColor, boolean grassy, boolean snowy) {
        if (snowy) {
            return BlastEffects.mix(mapColor == 0 ? 0xFFFFFF : mapColor, 0xF4F8FC, 0.7F);
        }
        if (mapColor == 0) {
            return 0xA69684;
        }
        if (grassy) {
            return BlastEffects.mix(BlastEffects.mix(mapColor, 0x8A7460, 0.78F), 0xEAE2D6, 0.25F);
        }
        return BlastEffects.mix(mapColor, 0xE6DFD5, 0.3F);
    }

    /** How many ticks ago (0..1) the blast front passed {@code horiz} inside this tick's {@code [prev, now]} sweep. */
    static float subTick(double horiz, float prev, float now) {
        return (float) Math.clamp((now - horiz) / Math.max(now - prev, 1.0E-4F), 0.0, 1.0);
    }

    private static void sweep(ParticleEngine engine, ClientLevel level, Vec3 eye, Wave wave) {
        float prev = radiusAt(wave.waveReach, wave.age - 1, wave.ticks);
        float now = Math.min(radiusAt(wave.waveReach, wave.age, wave.ticks), wave.dustReach);
        float inner = Math.max(prev, wave.radius * 0.85F);
        if (now <= inner) {
            return;
        }
        float mid = 0.5F * (inner + now);
        float midFalloff = falloff(mid, wave.dustReach);
        if (midFalloff < MIN_FALLOFF) {
            return;
        }
        RandomSource random = level.getRandom();
        float scale = wave.radius / 4.0F;
        float sizeScale = Mth.sqrt(Math.clamp(scale, 0.35F, 6.5F));
        float flingScale = Mth.sqrt(Math.clamp(scale, 0.4F, 5.0F));
        float pace = Mth.sqrt((float) TICKS / wave.ticks);
        // Wider rings have much larger circumference, so add spots as the front moves out to keep a continuous curtain.
        float perimeter = Math.clamp(mid / 12.0F, 1.0F, 3.0F);
        // Scale down when a tick's band is clipped by inner/dustReach so the first clipped band doesn't bunch into a ring.
        float bandShare = Math.min((now - inner) / Math.max(now - prev, 0.1F), 1.0F);
        int spots = Math.min(BlastEffects.count(random, (18.0F + 38.0F * midFalloff) * Mth.sqrt(Math.max(scale, 0.25F))
            * Math.min(wave.amount, 1.8F) * pace * perimeter * bandShare), 130);
        if (spots <= 0) {
            return;
        }
        double originY = wave.center.y + Math.min(1.0 + wave.radius * 0.22, 3.5);
        double innerSq = (double) inner * inner;
        double nowSq = (double) now * now;
        for (int i = 0; i < spots; i++) {
            double angle = Math.PI * 2.0 * (i + random.nextDouble()) / spots;
            double dirX = Math.cos(angle);
            double dirZ = Math.sin(angle);
            // Area-uniform across the swept annulus, with sub-tick pre-advance so consecutive ticks form a seamless ramp.
            double horiz = Math.sqrt(Mth.lerp(random.nextDouble(), innerSq, nowSq));
            double x = wave.center.x + dirX * horiz;
            double z = wave.center.z + dirZ * horiz;
            if (eye.distanceToSqr(x, wave.ground, z) > MAX_VIEW * MAX_VIEW) {
                continue;
            }
            SurfaceHit surface = surface(level, x, z, Math.min(wave.center.y, wave.ground), horiz);
            if (surface == null || surface.looseness <= 0.0F) {
                continue;
            }
            if (!reached(level, wave.center.x, originY, wave.center.z, x, surface.top + 1.0, z)) {
                continue;
            }
            float dist = (float) Math.hypot(horiz, surface.top - wave.center.y);
            float hit = falloff(dist, wave.dustReach) * surface.looseness;
            if (hit < MIN_FALLOFF) {
                continue;
            }
            // Gently widen outer wisps per-puff on big blasts without leaving discrete per-tick size steps or chunky lumps.
            float spread = wave.radius > 6.0F ? (float) Math.clamp(1.0 + (horiz - 14.0) / 70.0, 1.0, 1.45) : 1.0F;
            float elapsed = subTick(horiz, prev, now);
            lift(engine, level, random, x, surface.top, z, dirX, dirZ, hit, sizeScale, flingScale, spread, elapsed, surface.color);
        }
    }

    /** Lifts a ragged dust wisp (and a low companion offset radially and tangentially) as the blast front passes. */
    private static void lift(ParticleEngine engine, ClientLevel level, RandomSource random, double x, double top, double z,
        double dirX, double dirZ, float hit, float sizeScale, float flingScale, float spread, float elapsed, int color) {
        float strength = Math.min(hit, 1.35F);
        float fling = (0.30F + 1.05F * strength) * flingScale;
        float body = sizeScale * (0.42F + 0.58F * Math.min(strength, 1.0F)) * spread;
        // Start slightly frayed so lifted terrain dust reads as airy wisps rather than solid clumps.
        int minFrame = strength > 0.55F ? 1 : strength > 0.25F ? 2 : 3;

        // Primary flung-up puff: kicked upward off the ground, rolling outward and settling back down.
        double out = (0.08 + random.nextDouble() * 0.09) * fling * (1.0 + 0.25 * (spread - 1.0));
        double up = (0.22 + random.nextDouble() * 0.24) * fling / Math.sqrt(spread);
        float start = (0.22F + random.nextFloat() * 0.10F) * body;
        float end = (0.72F + random.nextFloat() * 0.36F) * body;
        int life = (int) ((15 + random.nextInt(11)) * (0.7F + 0.5F * Math.min(strength, 1.0F)));
        BlastEffects.launch(engine, new DustPuff(level, x, top + 0.12, z,
            dirX * out + (random.nextDouble() - 0.5) * 0.04, up, dirZ * out + (random.nextDouble() - 0.5) * 0.04,
            life, start, end, 0.20F, 0.88, 0.014, color, minFrame, elapsed));

        // Stronger inner/mid wave also lifts a broader low companion offset both sideways and radially to avoid tracing rings.
        if (strength > 0.16F) {
            double side = (random.nextDouble() - 0.5) * 1.6 * sizeScale;
            double radial = (random.nextDouble() - 0.5) * 1.8 * sizeScale;
            double sx = x - dirZ * side + dirX * radial;
            double sz = z + dirX * side + dirZ * radial;
            if (Solids.at(level, sx, top - 0.25, sz) && !Solids.blocks(level, sx, top + 0.15, sz, Solids.Medium.AIR)) {
                double lowOut = (0.10 + random.nextDouble() * 0.08) * fling * (1.0 + 0.25 * (spread - 1.0));
                double lowUp = (0.11 + random.nextDouble() * 0.11) * fling / Math.sqrt(spread);
                float lowStart = (0.28F + random.nextFloat() * 0.10F) * body;
                float lowEnd = (0.82F + random.nextFloat() * 0.34F) * body;
                BlastEffects.launch(engine, new DustPuff(level, sx, top + 0.10, sz,
                    dirX * lowOut, lowUp, dirZ * lowOut,
                    life + 2 + random.nextInt(6), lowStart, lowEnd, 0.18F, 0.87, 0.008, color, Math.min(minFrame + 1, 3), elapsed));
            }
        }
    }

    /** Finds the dry solid ground surface at {@code (x, z)} near the height of the ground under the blast, climbing slopes or stepping down hills. */
    private static @Nullable SurfaceHit surface(ClientLevel level, double x, double z, double groundY, double horiz) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        int startY = Mth.floor(groundY) + 1;
        if (!level.hasChunkAt(POS.set(bx, startY, bz))) {
            return null;
        }
        int maxUp = Math.min(Math.max(4, (int) (horiz * 0.55)), 12);
        int maxDown = Math.min(Math.max(5, (int) (horiz * 0.75) + 2), 18);

        // If the probe starts inside a slope or wall, step up until open air is reached.
        int airY = startY;
        while (airY <= startY + maxUp && Solids.at(level, x, airY + 0.5, z)) {
            airY++;
        }
        if (airY > startY + maxUp) {
            return null;
        }
        // Step down from air until the first solid block (or abort on water/lava).
        int minY = startY - maxDown;
        for (int y = airY - 1; y >= minY; y--) {
            POS.set(bx, y, bz);
            BlockState state = level.getBlockState(POS);
            if (!state.getFluidState().isEmpty()) {
                return null;
            }
            if (state.isAir()) {
                continue;
            }
            VoxelShape shape = state.getCollisionShape(level, POS);
            if (shape.isEmpty()) {
                continue;
            }
            double top = y + shape.max(Direction.Axis.Y);
            // Check what sits directly on top (water stops dust; a snow carpet turns it into snow dust).
            BlockState above = level.getBlockState(POS.set(bx, y + 1, bz));
            if (!above.getFluidState().isEmpty()) {
                return null;
            }
            boolean snowCover = above.is(Blocks.SNOW);
            BlockState material = snowCover ? above : state;
            float loose = looseness(material);
            if (loose <= 0.0F) {
                return null;
            }
            POS.set(bx, snowCover ? y + 1 : y, bz);
            int mapColor = Ground.dust(level, POS, material);
            boolean snowy = snowCover || material.is(BlockTags.SNOW)
                || material.getSoundType() == SoundType.SNOW || material.getSoundType() == SoundType.POWDER_SNOW;
            boolean grassy = !snowy && (material.is(Blocks.GRASS_BLOCK)
                || material.getSoundType() == SoundType.GRASS || material.getSoundType() == SoundType.MOSS);
            return new SurfaceHit(top, loose, dustColor(mapColor, grassy, snowy));
        }
        return null;
    }

    /** Whether the blast wave can reach {@code (tx, ty, tz)} without passing through a solid wall or ceiling. */
    private static boolean reached(ClientLevel level, double ox, double oy, double oz, double tx, double ty, double tz) {
        double dx = tx - ox;
        double dy = ty - oy;
        double dz = tz - oz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len <= 2.5) {
            return true;
        }
        int steps = Math.max(2, (int) (len / 1.5));
        double start = Math.min(1.5 / len, 0.35);
        double end = Math.max(1.0 - 0.8 / len, start);
        for (int i = 0; i <= steps; i++) {
            double t = Mth.lerp((double) i / steps, start, end);
            if (Solids.at(level, ox + dx * t, oy + dy * t, oz + dz * t)) {
                return false;
            }
        }
        return true;
    }
}
