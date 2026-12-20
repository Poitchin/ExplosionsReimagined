package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * What something huge under water raises instead of a {@link MushroomCloud}: a tall column of white water that keeps
 * climbing while the blasts go on, stalls, and falls back into a wide ring of mist rolling out over the water.
 */
final class WaterColumn {
    private static final List<WaterColumn> COLUMNS = new ArrayList<>();
    private static final int MAX_COLUMNS = 3;
    /** How long it keeps being fed after the last blast, in ticks. */
    private static final int FED = 20;

    private final ClientLevel level;
    private final double x;
    private final double z;
    private final double surface;
    private final float share;
    private final int foam;
    private float size;
    private float wanted;
    private int quiet;
    private float owed;
    private boolean fallen;

    private WaterColumn(ClientLevel level, Vec3 center, Water water, float size, float share, BlastProfile profile) {
        this.level = level;
        this.x = center.x;
        this.z = center.z;
        this.surface = water.surface();
        this.size = size;
        this.wanted = size;
        this.share = share;
        this.foam = BlastEffects.mix(water.color(), profile.water().foam(), 0.88F);
    }

    static void clear() {
        COLUMNS.clear();
    }

    static WaterColumn rise(Minecraft minecraft, ClientLevel level, Vec3 center, Water water, float size, BlastProfile profile) {
        float share = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        if (share <= 0.0F || COLUMNS.size() >= MAX_COLUMNS) {
            return null;
        }
        WaterColumn column = new WaterColumn(level, center, water, size, share, profile);
        COLUMNS.add(column);
        return column;
    }

    /** @param size the size of all that has gone off so far; @param quiet ticks since the last of it */
    void feed(float size, int quiet) {
        this.wanted = Math.min(size, 48.0F);
        this.quiet = quiet;
    }

    static void tickAll(Minecraft minecraft) {
        COLUMNS.removeIf(column -> !column.tick(minecraft));
    }

    /** How high it reaches, in blocks. */
    static double height(float size) {
        return Math.min(size * 2.2, 70.0);
    }

    private boolean tick(Minecraft minecraft) {
        this.quiet++;
        this.size += (this.wanted - this.size) * 0.07F;
        RandomSource random = this.level.getRandom();
        float share = Math.min(this.share, 1.5F);
        if (this.quiet < FED) {
            double height = height(this.size);
            double fastest = Math.sqrt(2.0 * Surface.GRAVITY * height);
            int flight = Surface.flightTicks(height);
            float wide = this.size * 0.18F;
            this.owed += 9.0F * share;
            for (; this.owed >= 1.0F; this.owed--) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = Math.sqrt(random.nextDouble()) * wide;
                double sx = this.x + Mth.cos((float) angle) * out;
                double sz = this.z + Mth.sin((float) angle) * out;
                if (Solids.blocks(this.level, sx, this.surface - 0.1, sz, Solids.Medium.WATER)) {
                    continue;
                }
                double speed = fastest * (0.7 + random.nextDouble() * 0.3);
                float big = this.size * (0.055F + random.nextFloat() * 0.035F);
                minecraft.particleEngine.add(new SprayParticle(this.level, sx, this.surface + 0.3, sz, Mth.cos((float) angle) * speed * 0.08, speed,
                    Mth.sin((float) angle) * speed * 0.08, flight + 10 + random.nextInt(20), big * 0.6F, big * 1.3F, 0.1F, 0.985, Surface.GRAVITY, this.foam,
                    0.18F));
            }
        } else if (!this.fallen && this.quiet > FED + 25) {
            // The column has come down: what it brings down rolls out over the water.
            this.fallen = true;
            int ring = BlastEffects.count(random, 60.0F * share);
            for (int i = 0; i < ring; i++) {
                double angle = Math.PI * 2.0 * (i + random.nextDouble()) / ring;
                double speed = this.size * (0.04 + random.nextDouble() * 0.02);
                float big = this.size * (0.065F + random.nextFloat() * 0.045F);
                minecraft.particleEngine.add(new SprayParticle(this.level, this.x + Math.cos(angle) * this.size * 0.3, this.surface + 0.5 + random.nextDouble() * big,
                    this.z + Math.sin(angle) * this.size * 0.3, Math.cos(angle) * speed, 0.03, Math.sin(angle) * speed, 70 + random.nextInt(40), big * 0.6F,
                    big * 1.5F, 0.07F, 0.94, 0.002, this.foam, 0.0F));
            }
            int patches = BlastEffects.count(random, 60.0F * share);
            for (int i = 0; i < patches; i++) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = this.size * (0.08 + Math.sqrt(random.nextDouble()) * 0.35);
                double fx = this.x + Math.cos(angle) * out;
                double fz = this.z + Math.sin(angle) * out;
                if (Solids.blocks(this.level, fx, this.surface - 0.1, fz, Solids.Medium.WATER)) {
                    continue;
                }
                double speed = this.size * (0.018 + random.nextDouble() * 0.018);
                float big = Math.min(this.size * (0.045F + random.nextFloat() * 0.035F), 1.6F);
                minecraft.particleEngine.add(new FoamParticle(this.level, fx, this.surface, fz, Math.cos(angle) * speed, Math.sin(angle) * speed,
                    95 + random.nextInt(75), big * 0.65F, big * 1.3F, this.foam));
            }
            Ripple.add(this.level, new Vec3(this.x, this.surface, this.z), this.size * 2.5F, 0.8F, 60, this.foam, 0);
        }
        return !this.fallen;
    }
}
