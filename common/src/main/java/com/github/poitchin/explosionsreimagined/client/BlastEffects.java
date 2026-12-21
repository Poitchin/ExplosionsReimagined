package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * What a blast looks like, in the order it happens: a flash, a fireball that swells and cools into dark smoke, burning
 * fragments trailing smoke, a ring of dust rolling out along the ground, and a column of smoke rising after it.
 */
final class BlastEffects {
    /** Blasts this recent (in ticks) and this near (in blocks) share the particles between them. */
    private static final int CROWD_TICKS = 16;
    private static final double CROWD_RANGE = 24.0;
    /** At least this long between flashes of the whole sky, in ticks, so chained TNT doesn't strobe. */
    private static final int SKY_FLASH_GAP = 30;

    /** A crater still smoking. */
    private static final class Smoulder {
        final Vec3 center;
        final float radius;
        final float amount;
        final int color;
        final BlastProfile profile;
        final int ticks;
        /** Water surface height if the blast was in or over water, so smoulder smoke never spawns underwater; NaN on land. */
        final double waterSurface;
        int age;

        Smoulder(Vec3 center, float radius, float amount, int color, BlastProfile profile, int ticks, double waterSurface) {
            this.center = center;
            this.radius = radius;
            this.amount = amount;
            this.color = color;
            this.profile = profile;
            this.ticks = ticks;
            this.waterSurface = waterSurface;
        }
    }

    /** Bubbles still coming up from a blast under water. */
    private static final class Fizz {
        final Vec3 center;
        final float radius;
        final Water water;
        final float amount;
        final int ticks;
        int age;

        Fizz(Vec3 center, float radius, Water water, float amount, int ticks) {
            this.center = center;
            this.radius = radius;
            this.water = water;
            this.amount = amount;
            this.ticks = ticks;
        }
    }

    private static final List<Smoulder> SMOULDERING = new ArrayList<>();
    private static final List<Fizz> FIZZING = new ArrayList<>();
    private static int clock;
    private static int lastSkyFlash = -SKY_FLASH_GAP;

    private BlastEffects() {
    }

    static void clear() {
        SMOULDERING.clear();
        FIZZING.clear();
        Surface.clear();
        Ripple.clear();
        Flash.clear();
        Shockwave.clear();
        GroundDust.clear();
        lastSkyFlash = clock - SKY_FLASH_GAP;
    }

    static void start(Minecraft minecraft, ClientLevel level, Boom boom) {
        Vec3 center = boom.center();
        float radius = boom.radius();
        BlastProfile profile = boom.profile();
        Sprites.Flames flames = Sprites.flames(profile.fire());
        RandomSource random = level.getRandom();
        ParticleEngine engine = minecraft.particleEngine;
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(center);

        float shareOfCrowd = shareOfCrowd(center);
        // The cloud shows the smoke of it all; that of each blast on its own only clutters the sky.
        float linger = profile.smoke().linger() * (Chain.isBigAt(center) ? 0.45F : 1.0F);
        flash(minecraft, level, boom, distance, shareOfCrowd);
        Openness openness = boom.openness();
        float confined = openness == null ? 0.0F : openness.confined();
        Water water = boom.water();
        // Under water the fire, smoke and dust give way to churned water, bubbles and silt.
        float dry = Water.dry(water);

        // Fewer, as they can't be told apart, from far away.
        float far = distance > 96.0 ? 0.55F : 1.0F;
        float amount = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft) * shareOfCrowd * far;
        Ground ground = boom.ground();
        int dust = ground == null ? 0x9A9A9A : ground.color();
        int smoke = mix(profile.smoke().color(), dust, profile.smoke().ground());
        if (BoomConfig.get().shockwave && profile.shockwave().strength() > 0.0F && shareOfCrowd > 0.4F && distance < radius * 30.0F) {
            Shockwave.add(level, boom, 1.0F - 0.6F * confined);
        }
        if (amount > 0.0F && profile.dust() > 0.0F && shareOfCrowd > 0.4F && distance < radius * 30.0F) {
            GroundDust.add(boom, amount * profile.dust() * dry);
        }
        // Always record in SMOULDERING so shareOfCrowd() throttles crowded underwater chains too,
        // but don't emit a lingering crater smoke column from open water or from under ice.
        float smoulderAmount = water == null ? amount : water.capped() || water.under() >= 0.4F || ground == null ? 0.0F : amount * dry;
        SMOULDERING.add(new Smoulder(center, radius, smoulderAmount, smoke, profile, 30 + (int) (radius * 7.0F),
            water == null ? Double.NaN : water.surface()));
        Surface.schedule(minecraft, boom, amount);
        if (water != null) {
            FIZZING.add(new Fizz(center, radius, water, amount * water.under() * profile.water().bubbles(), 40 + (int) (radius * 8.0F)));
        }
        if (amount <= 0.0F) {
            return;
        }
        // Particles grow with the blast, so their number needs to grow only a little.
        float scale = radius / 4.0F;
        float number = amount * Mth.sqrt(Math.max(scale, 0.25F));
        // Over ground or water, a blast goes out and up.
        double ceiling = ground == null && water == null ? -1.0 : 0.0;
        if (water != null) {
            underWater(engine, level, boom, water, number, scale, random);
        }

        for (int i = count(random, 54.0F * number * profile.fire().amount() * dry); i > 0; i--) {
            // In a tunnel most of it rushes along.
            boolean along = random.nextFloat() < confined * 0.75F;
            Vec3 way = along ? openness.wayOut(random) : direction(random, ceiling);
            // Cube root: evenly through the ball rather than bunched in the middle.
            double reach = radius * Math.cbrt(random.nextDouble());
            double speed = reach * 0.30 * (along ? openness.push() : 1.0);
            float size = scale * (1.1F + random.nextFloat() * 0.7F);
            int fire = Math.max((int) ((7 + random.nextInt(8)) * profile.fire().burn()), 1);
            double x = center.x + way.x * 0.3 * scale;
            double y = center.y + way.y * 0.3 * scale;
            double z = center.z + way.z * 0.3 * scale;
            // In a puddle or just below the waterline, the dry share of the fireball vents out above the surface.
            if (water != null && !water.capped() && y < water.surface() + 0.15) {
                y = water.surface() + 0.15 + random.nextDouble() * 0.25;
            }
            if (water != null && Solids.blocks(level, x, y, z, Solids.Medium.AIR)) {
                continue;
            }
            engine.add(new PuffParticle(level, x, y, z, way.x * speed, way.y * speed, way.z * speed, flames, fire,
                fire + (int) ((24 + random.nextInt(40)) * linger),
                size * 0.55F, size * 1.25F, 0.28F, along ? 0.82 : 0.72, 0.008 + random.nextDouble() * 0.012, smoke));
        }

        for (int i = count(random, 34.0F * number * profile.embers().amount() * dry); i > 0; i--) {
            Vec3 way = random.nextFloat() < confined * 0.8F ? openness.wayOut(random) : direction(random, ceiling);
            double speed = (0.45 + random.nextDouble() * 0.75) * Mth.sqrt(scale) * profile.embers().speed();
            boolean streamer = i % 5 == 0;
            double ey = water != null && !water.capped() ? Math.max(center.y + 0.2, water.surface() + 0.2) : center.y + 0.2;
            engine.add(new EmberParticle(level, center.x, ey, center.z, way.x * speed, way.y * speed * 0.8 + 0.22, way.z * speed,
                profile.embers().sprite(), flames, 18 + random.nextInt(26), streamer ? 0.16F : 0.08F + random.nextFloat() * 0.06F, streamer ? 13 : 0, Math.min(scale, 1.0F), smoke));
        }

        if (ground != null && water != null && ground.y() < water.surface()) {
            silt(engine, level, boom, ground, water, number, scale, random);
        } else if (ground != null) {
            int light = mix(dust, 0xFFFFFF, 0.25F);
            int ring = count(random, 40.0F * number * profile.dust());
            for (int i = 0; i < ring; i++) {
                double angle = Math.PI * 2.0 * (i + random.nextDouble()) / ring;
                double speed = radius * (0.13 + random.nextDouble() * 0.09);
                if (random.nextFloat() < confined * 0.85F) {
                    Vec3 way = openness.wayOut(random);
                    angle = Math.atan2(way.z, way.x);
                    speed *= openness.push();
                }
                double out = radius * 0.35;
                float size = scale * (0.5F + random.nextFloat() * 0.35F);
                engine.add(new PuffParticle(level, center.x + Math.cos(angle) * out, ground.y() + 0.25 + random.nextDouble() * 0.3,
                    center.z + Math.sin(angle) * out, Math.cos(angle) * speed, 0.02 + random.nextDouble() * 0.04, Math.sin(angle) * speed,
                    24 + random.nextInt(26), size * 0.5F, size * 1.5F, 0.16F, 0.87, 0.001, light));
            }
        }
    }

    /**
     * A blast under water: its gas swells as a ball of churned white water, falls back in and swells again, and a burst of
     * bubbles races out of it. The bubbles keep coming up for a while after (see {@link Fizz}).
     */
    private static void underWater(ParticleEngine engine, ClientLevel level, Boom boom, Water water, float number, float scale, RandomSource random) {
        Vec3 center = boom.center();
        float radius = boom.radius();
        float wet = water.under();
        int churn = mix(water.color(), boom.profile().water().foam(), 0.8F);
        // Only deeply submerged gas bubbles oscillate; shallow ones vent straight through the surface.
        float pulse = Math.clamp((water.depth() / Math.max(radius, 0.1F) - 0.5F) / 0.5F, 0.0F, 1.0F);
        double subY = Math.min(center.y, water.surface() - 0.2);
        for (int i = count(random, 34.0F * number * wet); i > 0; i--) {
            Vec3 way = direction(random, -1.0);
            double reach = radius * Math.cbrt(random.nextDouble());
            double speed = reach * 0.24;
            double x = center.x + way.x * 0.3 * scale;
            double y = Math.min(subY + way.y * 0.3 * scale, water.surface() - 0.15);
            double z = center.z + way.z * 0.3 * scale;
            if (Solids.blocks(level, x, y, z, Solids.Medium.WATER)) {
                continue;
            }
            float size = scale * (1.0F + random.nextFloat() * 0.6F);
            engine.add(new ChurnParticle(level, x, y, z, way.x * speed, way.y * speed, way.z * speed, 22 + random.nextInt(24), size * 0.45F, size * 1.2F,
                0.35F, 0.72, 0.02, churn, pulse));
        }
        for (int i = count(random, 90.0F * number * wet * boom.profile().water().bubbles()); i > 0; i--) {
            Vec3 way = direction(random, -1.0);
            double out = radius * 0.5 * Math.cbrt(random.nextDouble());
            double speed = (1.0 + random.nextDouble() * 2.5) * Mth.sqrt(scale);
            double x = center.x + way.x * out;
            double y = Math.min(subY + way.y * out, water.surface() - 0.15);
            double z = center.z + way.z * out;
            if (Solids.blocks(level, x, y, z, Solids.Medium.WATER)) {
                continue;
            }
            bubble(engine, x, y, z, way.x * speed, way.y * speed, way.z * speed, 1.2F + random.nextFloat() * 2.2F);
        }
    }

    /** Silt stirred up from the bed of the water, rolling out slowly and hanging in it. */
    private static void silt(ParticleEngine engine, ClientLevel level, Boom boom, Ground ground, Water water, float number, float scale, RandomSource random) {
        Vec3 center = boom.center();
        float radius = boom.radius();
        int color = mix(mix(ground.color(), 0xFFFFFF, 0.25F), water.color(), 0.2F);
        // Keep silt sized to the water column above the bed so it doesn't poke out of a shallow puddle.
        double headroom = Math.max(water.surface() - ground.y(), 0.25);
        float maxSize = (float) Math.min(scale * 1.25, headroom * 0.45);
        int ring = count(random, 28.0F * number * boom.profile().dust() * water.under());
        for (int i = 0; i < ring; i++) {
            double angle = Math.PI * 2.0 * (i + random.nextDouble()) / ring;
            double speed = radius * (0.06 + random.nextDouble() * 0.05);
            double out = radius * 0.3;
            double x = center.x + Math.cos(angle) * out;
            double y = Math.min(ground.y() + 0.2 + random.nextDouble() * 0.25, water.surface() - 0.15);
            double z = center.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, y, z, Solids.Medium.WATER)) {
                continue;
            }
            float size = Math.min(scale * (0.45F + random.nextFloat() * 0.3F), maxSize);
            engine.add(new PuffParticle(level, x, y, z, Math.cos(angle) * speed, 0.01 + random.nextDouble() * 0.02, Math.sin(angle) * speed,
                50 + random.nextInt(40), size * 0.5F, Math.min(size * 1.6F, maxSize * 1.25F), 0.08F, 0.9, 0.0003, color).inWater());
        }
    }

    /** One of the game's own bubbles, made bigger: they rise, wobble and are gone as soon as they leave the water. */
    private static void bubble(ParticleEngine engine, double x, double y, double z, double xd, double yd, double zd, float size) {
        Particle bubble = engine.createParticle(ParticleTypes.BUBBLE_COLUMN_UP, x, y, z, xd, yd, zd);
        if (bubble != null) {
            bubble.scale(size);
        }
    }

    /** What a chain of explosions adds each time it has grown a good deal: a flash, a wave and a wall of dust of its own size. */
    static void surge(Minecraft minecraft, ClientLevel level, Vec3 center, float size, boolean silent, BlastProfile profile, boolean open,
        @Nullable Water water) {
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(center);
        if (BoomConfig.get().flash && !minecraft.options.hideLightningFlash().get() && profile.flash().size() > 0.0F && inSight(minecraft, level, center)) {
            // Under water, a dim glow in it.
            int color = water == null ? profile.flash().color() : mix(0, mix(profile.flash().color(), 0x9FE8FF, 0.7F), 0.45F);
            Flash.add(center.add(0.0, size * 0.2, 0.0), size * 4.0F * profile.flash().size() * (water == null ? 1.0F : 0.7F), color);
        }
        Ground ground = Ground.under(level, center, Math.min(size, 24.0F));
        float amount = Math.min(BoomConfig.get().smoke * BoomConfig.particleShare(minecraft), 1.5F);
        Boom whole = new Boom(center, size * 0.8F, silent, profile, ground, null, water);
        if (BoomConfig.get().shockwave && profile.shockwave().strength() > 0.0F && distance < size * 30.0F) {
            Shockwave.surge(level, whole);
        }
        if (water != null) {
            // A dome and plume of its own size break the surface.
            Surface.schedule(minecraft, whole, amount);
            return;
        }
        if (amount > 0.0F && profile.dust() > 0.0F && distance < size * 30.0F) {
            GroundDust.surge(whole, amount * profile.dust());
        }
        if (ground == null || !open) {
            return;
        }
        RandomSource random = level.getRandom();
        int light = mix(ground.color(), 0xFFFFFF, 0.2F);
        int ring = count(random, 70.0F * amount * profile.dust());
        for (int i = 0; i < ring; i++) {
            double angle = Math.PI * 2.0 * (i + random.nextDouble()) / ring;
            double speed = size * (0.055 + random.nextDouble() * 0.035);
            float big = size * (0.07F + random.nextFloat() * 0.05F);
            minecraft.particleEngine.add(new PuffParticle(level, center.x + Math.cos(angle) * size * 0.4, ground.y() + 0.5 + random.nextDouble() * big,
                center.z + Math.sin(angle) * size * 0.4, Math.cos(angle) * speed, 0.02 + random.nextDouble() * 0.05, Math.sin(angle) * speed,
                45 + random.nextInt(45), big * 0.6F, big * 1.7F, 0.06F, 0.94, 0.001, light));
        }
    }

    private static void flash(Minecraft minecraft, ClientLevel level, Boom boom, double distance, float shareOfCrowd) {
        if (!BoomConfig.get().flash || minecraft.options.hideLightningFlash().get()) {
            return;
        }
        Vec3 center = boom.center();
        BlastProfile.Flash look = boom.profile().flash();
        Water water = boom.water();
        float wet = Water.wet(water);
        // Water swallows the light, the red first, and the more of it the deeper the blast: from deep down the water
        // round it only lights up, wide and dim.
        float through = water == null ? 1.0F : Math.clamp(1.0F - water.depth() / (boom.radius() * 2.5F), 0.0F, 1.0F);
        float size = look.size() * (1.0F - wet + wet * (0.55F + 0.25F * through));
        float bright = 1.0F - wet + wet * (0.3F + 0.5F * through);
        if (look.size() > 0.0F && shareOfCrowd > 0.5F && inSight(minecraft, level, center)) {
            Flash.add(center.add(0.0, 0.3, 0.0), boom.radius() * 5.0F * size, mix(0, mix(look.color(), 0x9FE8FF, wet * 0.7F), bright));
        }
        // Near and in the open, the surroundings light up too, as they do for lightning.
        if (wet < 0.5F && distance < boom.radius() * 16.0F && clock - lastSkyFlash >= SKY_FLASH_GAP && level.canSeeSky(BlockPos.containing(center).above())) {
            lastSkyFlash = clock;
            level.setSkyFlashTime(2);
        }
    }

    /** Whether the camera can see a blast, or at least the air just over it. */
    private static boolean inSight(Minecraft minecraft, ClientLevel level, Vec3 center) {
        Vec3 eye = minecraft.gameRenderer.mainCamera().position();
        return level.clip(new ClipContext(eye, center.add(0.0, 1.5, 0.0), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, minecraft.player)).getType()
            == HitResult.Type.MISS;
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        clock++;
        Flash.tick();
        Shockwave.tick();
        GroundDust.tick(minecraft, level);
        Ripple.tick();
        RandomSource random = level.getRandom();
        fizz(minecraft, level, random);
        Surface.tick(minecraft, level);
        for (Iterator<Smoulder> it = SMOULDERING.iterator(); it.hasNext(); ) {
            Smoulder crater = it.next();
            if (crater.age++ >= crater.ticks) {
                it.remove();
                continue;
            }
            if (crater.amount <= 0.0F) {
                continue;
            }
            float scale = crater.radius / 4.0F;
            float fading = 1.0F - (float) crater.age / crater.ticks;
            for (int i = count(random, 1.5F * crater.amount * crater.profile.smoke().column() * (0.35F + 0.65F * fading)); i > 0; i--) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = Math.sqrt(random.nextDouble()) * crater.radius * 0.45;
                double y = crater.center.y + random.nextDouble() * scale;
                if (!Double.isNaN(crater.waterSurface)) {
                    y = Math.max(y, crater.waterSurface + 0.15);
                }
                float size = scale * (0.7F + random.nextFloat() * 0.5F);
                minecraft.particleEngine.add(new PuffParticle(level, crater.center.x + Math.cos(angle) * out, y,
                    crater.center.z + Math.sin(angle) * out, (random.nextDouble() - 0.5) * 0.03, 0.10 + random.nextDouble() * 0.10,
                    (random.nextDouble() - 0.5) * 0.03, Sprites.flames(crater.profile.fire()), crater.age < 6 ? 4 : 0,
                    (int) ((55 + random.nextInt(50)) * crater.profile.smoke().linger()), size * 0.6F, size * 1.9F, 0.035F, 0.965,
                    0.004, crater.color));
            }
        }
    }

    private static void fizz(Minecraft minecraft, ClientLevel level, RandomSource random) {
        for (Iterator<Fizz> it = FIZZING.iterator(); it.hasNext(); ) {
            Fizz fizz = it.next();
            if (fizz.age++ >= fizz.ticks) {
                it.remove();
                continue;
            }
            Water water = fizz.water;
            float scale = fizz.radius / 4.0F;
            float fading = 1.0F - (float) fizz.age / fizz.ticks;
            for (int i = count(random, 3.0F * fizz.amount * (0.25F + 0.75F * fading * fading)); i > 0; i--) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = Math.sqrt(random.nextDouble()) * fizz.radius * 0.4;
                double bx = fizz.center.x + Math.cos(angle) * out;
                double by = Math.min(fizz.center.y + random.nextDouble() * scale, water.surface() - 0.2);
                double bz = fizz.center.z + Math.sin(angle) * out;
                if (Solids.blocks(level, bx, by, bz, Solids.Medium.WATER)) {
                    continue;
                }
                bubble(minecraft.particleEngine, bx, by, bz, 0.0, 0.2, 0.0, 1.0F + random.nextFloat() * 1.8F);
            }
            // Where they reach the top, they burst. Under ice they only gather.
            if (!water.capped() && water.depth() < 40.0F && fizz.age > water.depth() / 2.5F) {
                for (int i = count(random, 2.0F * fizz.amount * fading); i > 0; i--) {
                    double angle = random.nextDouble() * Math.PI * 2.0;
                    double out = Math.sqrt(random.nextDouble()) * (fizz.radius * 0.5 + water.depth() * 0.15);
                    double px = fizz.center.x + Math.cos(angle) * out;
                    double pz = fizz.center.z + Math.sin(angle) * out;
                    if (Solids.blocks(level, px, water.surface() - 0.1, pz, Solids.Medium.WATER)
                        || Solids.at(level, px, water.surface() + 0.1, pz)) {
                        continue;
                    }
                    minecraft.particleEngine.createParticle(ParticleTypes.BUBBLE_POP, px, water.surface() + 0.05, pz, 0.0, 0.02, 0.0);
                }
            }
        }
    }

    /** 1 for a blast on its own, less the more have just gone off around it. */
    private static float shareOfCrowd(Vec3 center) {
        int near = 0;
        for (Smoulder other : SMOULDERING) {
            if (other.age < CROWD_TICKS && other.center.distanceToSqr(center) < CROWD_RANGE * CROWD_RANGE) {
                near++;
            }
        }
        return Math.max(1.0F / (1.0F + 0.45F * near), 0.12F);
    }

    /** A random direction no lower than {@code lowest}: over ground, a blast goes out and up. */
    static Vec3 direction(RandomSource random, double lowest) {
        double y = Mth.lerp(random.nextDouble(), lowest, 1.0);
        double angle = random.nextDouble() * Math.PI * 2.0;
        double flat = Math.sqrt(Math.max(1.0 - y * y, 0.0));
        return new Vec3(Math.cos(angle) * flat, y, Math.sin(angle) * flat);
    }

    static int count(RandomSource random, float wanted) {
        int whole = (int) wanted;
        return whole + (random.nextFloat() < wanted - whole ? 1 : 0);
    }

    static int mix(int a, int b, float share) {
        int red = (int) Mth.lerp(share, a >> 16 & 0xFF, b >> 16 & 0xFF);
        int green = (int) Mth.lerp(share, a >> 8 & 0xFF, b >> 8 & 0xFF);
        int blue = (int) Mth.lerp(share, a & 0xFF, b & 0xFF);
        return red << 16 | green << 8 | blue;
    }
}
