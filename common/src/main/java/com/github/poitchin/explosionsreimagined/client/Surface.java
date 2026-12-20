package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * What a blast under water does to the top of it. Near the top: a dome of white water swells up at once, a plume of spray
 * shoots up after it and falls back as rain, and a ring of mist rolls out over the water. From deeper only a slow boil of
 * foam comes up, later. A hot blast (one whose profile asks for steam) steams.
 */
final class Surface {
    /** The water's pull on spray, per tick: close to debris gravity so water feels heavy rather than floaty. */
    static final double GRAVITY = 0.065;
    private static final int MAX_DUE = 24;

    private enum Part {
        DOME, PLUME, SURGE, BOIL, STEAM
    }

    /** A part still to come, or still coming. */
    private static final class Due {
        final Part part;
        final Vec3 at;
        final float radius;
        final float power;
        final float depth;
        final float number;
        final int foam;
        final int ticks;
        int wait;
        int age;

        Due(Part part, Vec3 at, float radius, float power, float depth, float number, int foam, int wait, int ticks) {
            this.part = part;
            this.at = at;
            this.radius = radius;
            this.power = power;
            this.depth = depth;
            this.number = number;
            this.foam = foam;
            this.wait = wait;
            this.ticks = ticks;
        }
    }

    private static final List<Due> DUE = new ArrayList<>();

    private Surface() {
    }

    static void clear() {
        DUE.clear();
    }

    /**
     * How hard the blast breaks the surface, 0..1: all of it when it went off in open water just under the top, nothing
     * when it is three times its size down.
     */
    static float power(float under, float spread, float depth, float radius) {
        return under * spread * Math.clamp(1.0F - depth / (radius * 3.0F), 0.0F, 1.0F);
    }

    /** Ticks until the plume comes up: the gas has to get there first. */
    static int plumeDelay(float depth) {
        return 1 + Math.round(depth / 2.0F);
    }

    /** Ticks until the foam of a deep blast comes up. */
    static int boilDelay(float depth) {
        return 4 + Math.round(depth / 1.5F);
    }

    /** How high the plume climbs, in blocks: highest from a little way down, lower and wider from the waterline. */
    static double plumeHeight(float radius, float depth, float power) {
        float down = depth / Math.max(radius, 0.1F);
        float best = Math.clamp(1.0F - Math.abs(down - 0.6F) / 0.6F, 0.0F, 1.0F);
        return radius * (1.1 + 1.5 * best) * power;
    }

    /** Approximate ticks for spray to rise to {@code height} and fall back into the water. */
    static int flightTicks(double height) {
        return Math.max((int) Math.round(2.15 * Math.sqrt(2.0 * Math.max(height, 0.5) / GRAVITY)), 8);
    }

    /** Below this the blast doesn't lift the water into a mound and a plume, only foam and drops. */
    static final float MOUND = 0.25F;

    /** @param amount the share of particles, as for its smoke */
    static void schedule(Minecraft minecraft, Boom boom, float amount) {
        Water water = boom.water();
        if (water == null || water.capped() || minecraft.level == null) {
            return;
        }
        float radius = boom.radius();
        float scale = radius / 4.0F;
        float number = amount * Mth.sqrt(Math.max(scale, 0.25F));
        Vec3 at = new Vec3(boom.center().x, water.surface(), boom.center().z);
        float depth = water.depth();
        float reach = water.under() * water.spread();
        BlastProfile.InWater look = boom.profile().water();
        float power = Math.min(power(water.under(), water.spread(), depth, radius) * look.plume(), 1.5F);
        boolean mound = power >= MOUND;
        int plume = plumeDelay(depth);
        int flight = mound ? flightTicks(plumeHeight(radius, depth, power)) : 0;
        boolean hot = look.steam() > 0.0F && reach > 0.2F && depth < radius * 2.0F;
        float boil = reach * Math.clamp(1.0F - depth / 40.0F, 0.0F, 1.0F);
        // Only a real plume rains back down; a deep boil just splashes softly where the foam surfaces.
        if (!boom.silent()) {
            BoomAudio.splash(minecraft, at, radius, Math.min(mound ? power : boil * 0.35F, 1.0F), mound ? plume : boilDelay(depth),
                mound ? Math.round(flight * 0.65F) : 0, hot ? Math.min(look.steam(), 1.0F) : 0.0F);
        }
        // The front of the blast showing on the water (subtle slick), then the swell of the plume falling back.
        int foam = BlastEffects.mix(water.color(), look.foam(), 0.88F);
        Ripple.add(minecraft.level, at, radius * 4.2F, Math.max(power * 0.65F, boil * 0.45F) * boom.profile().shockwave().strength(), 10 + Math.round(radius),
            foam, Math.round(depth / 8.0F));
        if (mound) {
            Ripple.add(minecraft.level, at, radius * 3.2F, power * 0.65F, 40, foam, plume + Math.round(flight * 0.72F));
        }
        if (amount <= 0.0F || DUE.size() >= MAX_DUE) {
            return;
        }
        if (power > 0.05F) {
            DUE.add(new Due(Part.DOME, at, radius, power, depth, number, foam, Math.round(depth / 6.0F), 1));
            if (mound) {
                DUE.add(new Due(Part.PLUME, at, radius, power, depth, number, foam, plume, 6));
                DUE.add(new Due(Part.SURGE, at, radius, power, depth, number, foam, plume + Math.round(flight * 0.70F), 1));
            } else {
                DUE.add(new Due(Part.SURGE, at, radius, power, depth, number, foam, plume + 6, 1));
            }
        }
        if (power < 0.35F && boil > 0.05F) {
            DUE.add(new Due(Part.BOIL, at, radius, boil, depth, number, foam, boilDelay(depth), 12));
        }
        if (hot) {
            DUE.add(new Due(Part.STEAM, at, radius, reach * look.steam(), depth, number, 0xE8EAEC, plume, 24));
        }
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        RandomSource random = level.getRandom();
        ParticleEngine engine = minecraft.particleEngine;
        for (Iterator<Due> it = DUE.iterator(); it.hasNext(); ) {
            Due due = it.next();
            if (due.wait > 0) {
                due.wait--;
                continue;
            }
            switch (due.part) {
                case DOME -> dome(engine, level, random, due);
                case PLUME -> plume(engine, level, random, due);
                case SURGE -> surge(engine, level, random, due);
                case BOIL -> boil(engine, level, random, due);
                case STEAM -> steam(engine, level, random, due);
            }
            if (++due.age >= due.ticks) {
                it.remove();
            }
        }
    }

    /** White water swelling up over the blast, the first thing seen of it. */
    private static void dome(ParticleEngine engine, ClientLevel level, RandomSource random, Due due) {
        float scale = due.radius / 4.0F;
        if (due.power < MOUND) {
            // Too little to lift the water into a mound: it only jumps up in drops where it breaks.
            for (int i = BlastEffects.count(random, 40.0F * due.number * Mth.sqrt(due.power / MOUND)); i > 0; i--) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = Math.sqrt(random.nextDouble()) * due.radius * 0.35;
                double x = due.at.x + Math.cos(angle) * out;
                double z = due.at.z + Math.sin(angle) * out;
                if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                    continue;
                }
                double up = (0.2 + random.nextDouble() * 0.25) * (0.6 + due.power / MOUND * 0.6) * Mth.sqrt(scale);
                drop(engine, random, x, due.at.y + 0.1, z, Math.cos(angle) * 0.05, up, Math.sin(angle) * 0.05);
            }
            return;
        }
        // A low, broad spray dome lifting smoothly off the water just before the central plume breaks through.
        float weak = 0.5F + 0.5F * due.power;
        for (int i = BlastEffects.count(random, 32.0F * due.number * Mth.sqrt(due.power)); i > 0; i--) {
            Vec3 way = BlastEffects.direction(random, 0.28);
            double out = due.radius * (0.15 + random.nextDouble() * 0.28);
            double x = due.at.x + way.x * out;
            double z = due.at.z + way.z * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            double speed = due.radius * 0.085 * (0.75 + random.nextDouble() * 0.4) * (0.55 + due.power);
            float size = scale * (0.52F + random.nextFloat() * 0.32F) * weak;
            engine.add(new SprayParticle(level, x, due.at.y + 0.15, z, way.x * speed, way.y * speed * 1.1, way.z * speed, 16 + random.nextInt(10),
                size * 0.65F, size * 1.15F, 0.32F, 0.92, 0.045, due.foam, 0.12F));
        }
    }

    /** Spray shooting up: steep and cohesive from a little way down, a wide flared collar at the waterline. */
    private static void plume(ParticleEngine engine, ClientLevel level, RandomSource random, Due due) {
        if (due.power < MOUND) {
            return;
        }
        float scale = due.radius / 4.0F;
        float down = due.depth / Math.max(due.radius, 0.1F);
        double height = plumeHeight(due.radius, due.depth, due.power);
        double wide = 0.48 - 0.33 * Math.clamp(down / 0.6F, 0.0F, 1.0F);
        // Right at the waterline, push spray outward into a flared crown around the fireball rather than burying it inside.
        double collar = Math.clamp(1.0 - down / 0.35, 0.0, 1.0);
        // Fast enough to reach that height against the pull of the water; later ticks taper down to keep the trunk connected.
        double fastest = Math.sqrt(2.0 * GRAVITY * height) * 1.12;
        double tail = 1.0 - 0.36 * due.age / due.ticks;
        int flight = flightTicks(height);
        float weak = 0.48F + 0.52F * due.power;
        for (int i = BlastEffects.count(random, 14.0F * due.number * Mth.sqrt(due.power)); i > 0; i--) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double r = random.nextDouble();
            double out = due.radius * (collar * (0.38 + 0.42 * Math.sqrt(r)) + (1.0 - collar) * Math.sqrt(r) * 0.28 * (1.0 + wide));
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            double lean = (wide + collar * 0.45) * (0.2 + 0.85 * r);
            double length = Math.sqrt(1.0 + lean * lean);
            // Center shoots highest; outer rim forms the shorter, wider skirt.
            double taper = 1.0 - 0.42 * r;
            double speed = fastest * tail * taper * (0.82 + random.nextDouble() * 0.22) / length;
            float size = scale * (0.42F + random.nextFloat() * 0.28F) * weak;
            int life = Math.max((int) Math.round(flight * taper * tail) + 8 + random.nextInt(10), 16);
            engine.add(new SprayParticle(level, x, due.at.y + 0.2, z, Math.cos(angle) * lean * speed, speed, Math.sin(angle) * lean * speed, life,
                size * 0.65F, size * 1.15F, 0.26F, 0.985, GRAVITY, due.foam, 0.28F));
        }
        for (int i = BlastEffects.count(random, 24.0F * due.number * due.power); i > 0; i--) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double r = random.nextDouble();
            double out = due.radius * (collar * (0.4 + 0.4 * Math.sqrt(r)) + (1.0 - collar) * Math.sqrt(r) * 0.35);
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            double lean = (wide + collar * 0.45 + 0.12) * (0.25 + 0.85 * r);
            double speed = fastest * tail * (0.45 + random.nextDouble() * 0.6);
            drop(engine, random, x, due.at.y + 0.2, z, Math.cos(angle) * lean * speed, speed, Math.sin(angle) * lean * speed);
        }
    }

    /** The plume falling back pushes a frothy patch and ring of foam out over the water, with a thin mist lifting off it. */
    private static void surge(ParticleEngine engine, ClientLevel level, RandomSource random, Due due) {
        float scale = due.radius / 4.0F;
        float weak = 0.48F + 0.52F * due.power;
        int ring = BlastEffects.count(random, 38.0F * due.number * Mth.sqrt(due.power));
        for (int i = 0; i < ring; i++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double band = Math.sqrt(random.nextDouble());
            double speed = due.radius * (0.045 + band * 0.055) * weak;
            double out = due.radius * (0.1 + band * 0.55);
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            float size = scale * (0.38F + random.nextFloat() * 0.28F) * weak;
            engine.add(new FoamParticle(level, x, due.at.y, z, Math.cos(angle) * speed, Math.sin(angle) * speed, 55 + random.nextInt(45), size * 0.65F,
                size * 1.15F, due.foam));
        }
        int mist = due.power < MOUND ? 0 : BlastEffects.count(random, 14.0F * due.number * Mth.sqrt(due.power));
        for (int i = 0; i < mist; i++) {
            double angle = Math.PI * 2.0 * (i + random.nextDouble()) / mist;
            double out = due.radius * (0.3 + random.nextDouble() * 0.25);
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            double speed = due.radius * (0.055 + random.nextDouble() * 0.035) * weak;
            float size = scale * (0.36F + random.nextFloat() * 0.24F) * weak;
            engine.add(new SprayParticle(level, x, due.at.y + 0.3, z, Math.cos(angle) * speed, 0.04 + random.nextDouble() * 0.03, Math.sin(angle) * speed,
                22 + random.nextInt(16), size * 0.55F, size * 1.3F, 0.14F, 0.9, 0.008, due.foam, 0.0F));
        }
    }

    /**
     * From deep down: the gas comes up as a patch of foam welling out from the middle, wider the deeper it came from, with
     * a little spray kicked up where it breaks.
     */
    private static void boil(ParticleEngine engine, ClientLevel level, RandomSource random, Due due) {
        float scale = due.radius / 4.0F;
        float left = 1.0F - (float) due.age / due.ticks;
        double wide = due.radius * 0.3 + due.depth * 0.1;
        for (int i = BlastEffects.count(random, 3.5F * due.number * Mth.sqrt(due.power) * (0.4F + 0.6F * left)); i > 0; i--) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double out = Math.sqrt(random.nextDouble()) * wide;
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            double speed = 0.035 + random.nextDouble() * 0.06;
            float size = scale * (0.36F + random.nextFloat() * 0.26F);
            engine.add(new FoamParticle(level, x, due.at.y, z, Math.cos(angle) * speed, Math.sin(angle) * speed, 55 + random.nextInt(45), size * 0.6F,
                size * 1.25F, due.foam));
        }
        for (int i = BlastEffects.count(random, 5.0F * due.number * Mth.sqrt(due.power) * left); i > 0; i--) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double out = Math.sqrt(random.nextDouble()) * wide;
            double x = due.at.x + Math.cos(angle) * out;
            double z = due.at.z + Math.sin(angle) * out;
            if (Solids.blocks(level, x, due.at.y - 0.1, z, Solids.Medium.WATER)) {
                continue;
            }
            drop(engine, random, x, due.at.y + 0.1, z, (random.nextDouble() - 0.5) * 0.06, 0.15 + random.nextDouble() * 0.15,
                (random.nextDouble() - 0.5) * 0.06);
        }
    }

    /** A drop of water jumping out of the surface. */
    private static void drop(ParticleEngine engine, RandomSource random, double x, double y, double z, double xd, double yd, double zd) {
        Particle drop = engine.createParticle(ParticleTypes.SPLASH, x, y, z, 0.0, 0.0, 0.0);
        if (drop != null) {
            drop.setParticleSpeed(xd, yd, zd);
            drop.setLifetime(40);
            drop.scale(1.4F + random.nextFloat() * 0.8F);
        }
    }

    /** A hot blast's fire meeting the water. */
    private static void steam(ParticleEngine engine, ClientLevel level, RandomSource random, Due due) {
        float scale = due.radius / 4.0F;
        float left = 1.0F - (float) due.age / due.ticks;
        for (int i = BlastEffects.count(random, 1.4F * due.number * due.power * left); i > 0; i--) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double out = Math.sqrt(random.nextDouble()) * due.radius * 0.6;
            float size = scale * (0.5F + random.nextFloat() * 0.4F);
            engine.add(new PuffParticle(level, due.at.x + Math.cos(angle) * out, due.at.y + 0.3, due.at.z + Math.sin(angle) * out,
                0.0, 0.05, 0.0, 40 + random.nextInt(30), size * 0.5F, size * 2.0F, 0.08F, 0.9, 0.012, due.foam));
        }
    }
}
