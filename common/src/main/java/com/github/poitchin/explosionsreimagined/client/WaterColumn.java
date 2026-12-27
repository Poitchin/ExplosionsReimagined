package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * What something huge under water raises instead of a {@link MushroomCloud}: a tall column of white water that keeps
 * climbing while the blasts go on, stalls, and falls back into a wide ring of mist rolling out over the water.
 */
final class WaterColumn {
    private static final List<WaterColumn> COLUMNS = new ArrayList<>();
    /** Columns still climbing. Past this the quietest gets no more water, and falls back. */
    private static final int MAX_COLUMNS = 3;
    /** How long it keeps being fed after the last blast, in ticks. */
    private static final int FED = 24;
    /** Ticks over which the collapsing column rolls out its base-surge mist wall across the water. */
    private static final int SURGE_TICKS = 8;

    private final ClientLevel level;
    private final double x;
    private final double z;
    private final double surface;
    private final float share;
    private final int foam;
    private float size;
    private float wanted;
    private boolean silent;
    private int wait;
    private int quiet;
    /** Set once it takes no more water, however long the blasts go on. */
    private boolean finished;
    private float owed;
    private int surgeAge;

    private WaterColumn(ClientLevel level, Vec3 center, Water water, float size, boolean silent, float share, BlastProfile profile) {
        this.level = level;
        this.x = center.x;
        this.z = center.z;
        this.surface = water.surface();
        float capped = Math.min(size, Chain.MAX_SIZE);
        this.size = capped;
        this.wanted = capped;
        this.silent = silent;
        this.wait = Math.round(water.depth() / 3.0F);
        this.share = share;
        this.foam = BlastEffects.mix(water.color(), profile.water().foam(), 0.88F);
    }

    static void clear() {
        COLUMNS.clear();
    }

    /** A new column, or null if smoke is turned off. */
    static @Nullable WaterColumn rise(Minecraft minecraft, ClientLevel level, Vec3 center, Water water, float size, boolean silent, BlastProfile profile) {
        float share = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        if (share <= 0.0F) {
            return null;
        }
        List<WaterColumn> climbing = COLUMNS.stream().filter(column -> !column.finished).toList();
        if (climbing.size() >= MAX_COLUMNS) {
            Chain.quietest(climbing, column -> column.quiet).finished = true;
        }
        WaterColumn column = new WaterColumn(level, center, water, size, silent, share, profile);
        COLUMNS.add(column);
        return column;
    }

    /** Whether it no longer stands for blasts still going off under it. */
    boolean isFinished() {
        return this.finished;
    }

    /** @param size the size of all that has gone off so far; @param quiet ticks since the last of it */
    void feed(float size, int quiet, boolean silent) {
        this.wanted = Math.min(size, Chain.MAX_SIZE);
        this.silent &= silent;
        if (quiet == 0) {
            this.quiet = 0;
        }
    }

    static void tickAll(Minecraft minecraft) {
        COLUMNS.removeIf(column -> !column.tick(minecraft));
    }

    /** How high it reaches, in blocks. */
    static double height(float size) {
        return Math.min(size * 2.2, 68.0);
    }

    /** Ticks after surface breach until the main column crashes back into the water and rolls out its base surge. */
    static int fallTicks(float size) {
        return Math.max(FED + 10, (int) Math.round(Surface.flightTicks(height(Math.min(size, Chain.MAX_SIZE))) * 0.72));
    }

    private boolean tick(Minecraft minecraft) {
        this.size += (this.wanted - this.size) * 0.07F;
        if (this.wait > 0) {
            this.wait--;
            return true;
        }
        this.quiet++;
        RandomSource random = this.level.getRandom();
        float share = Math.min(this.share, 1.5F);
        // Broad churning base with a thick, rounded central plume: highest in the middle, curving organically lower at the edges.
        float baseRadius = Math.min(this.size * 0.46F, 15.5F);
        if (this.quiet < FED && !this.finished) {
            double height = height(this.size);
            int flight = Surface.flightTicks(height);
            // Taper speed gently over the feed window so the plume stays dense down to the waterline.
            double tail = 1.0 - 0.34 * this.quiet / FED;
            float baseBig = Math.min(0.95F + Mth.sqrt(this.size) * 0.30F, 2.75F);
            this.owed += (20.0F + Math.min(this.size, 36.0F) * 0.5F) * share;
            for (; this.owed >= 1.0F; this.owed--) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                // Area-weighted radial distribution keeps the middle broad and rounded rather than a sharp spike.
                double radial = Math.sqrt(random.nextDouble());
                double out = radial * baseRadius;
                double sx = this.x + Mth.cos((float) angle) * out;
                double sz = this.z + Mth.sin((float) angle) * out;
                if (Solids.blocks(this.level, sx, this.surface - 0.1, sz, Solids.Medium.WATER)) {
                    continue;
                }
                // Convex dome/bell profile: broad rounded crest in the middle, sloping lower toward the outer edges,
                // with turbulent variation so it reads as boiling water rather than a geometric cone.
                double arch = Math.max(1.0 - radial * radial, 0.0);
                double heightShare = 0.14 + 0.86 * Math.pow(arch, 0.85);
                double targetHeight = height * heightShare * (0.72 + random.nextDouble() * 0.42);
                double vy = Math.sqrt(2.0 * Surface.GRAVITY * targetHeight) * tail * 1.04;
                double lean = 0.03 + 0.15 * radial * radial;
                float big = baseBig * (0.85F + random.nextFloat() * 0.42F);
                int life = Math.max((int) Math.round(flight * Math.sqrt(heightShare) * tail) + 14 + random.nextInt(16), 22);
                minecraft.particleEngine.add(new SprayParticle(this.level, sx, this.surface + 0.3, sz, Mth.cos((float) angle) * vy * lean, vy,
                    Mth.sin((float) angle) * vy * lean, life, big * 0.65F, big * 1.45F, 0.10F, Surface.PLUME_DRAG, Surface.GRAVITY, this.foam, 0.20F));
            }
        } else if (this.quiet >= fallTicks(this.size)) {
            // The column has crashed back down: roll a thick wall of base-surge mist and foam out over the water.
            if (this.surgeAge == 0) {
                Vec3 at = new Vec3(this.x, this.surface, this.z);
                Ripple.add(this.level, at, Math.min(this.size * 3.0F, 96.0F), 0.85F,
                    50 + Math.round(this.size * 0.8F), this.foam, 0);
                if (!this.silent) {
                    BoomAudio.spray(minecraft, at, this.size * 0.8F, 1.0F);
                }
            }
            float mistBig = Math.min(1.1F + Mth.sqrt(this.size) * 0.32F, 2.8F);
            int ring = BlastEffects.count(random, (14.0F + Math.min(this.size, 36.0F) * 0.4F) * share);
            for (int i = 0; i < ring; i++) {
                double angle = Math.PI * 2.0 * (i + random.nextDouble()) / Math.max(ring, 1);
                double startOut = baseRadius * (0.45 + 0.10 * this.surgeAge + random.nextDouble() * 0.25);
                double sx = this.x + Math.cos(angle) * startOut;
                double sz = this.z + Math.sin(angle) * startOut;
                if (Solids.blocks(this.level, sx, this.surface - 0.1, sz, Solids.Medium.WATER) || Solids.at(this.level, sx, this.surface + 0.5, sz)) {
                    continue;
                }
                double speed = Math.min(this.size, 36.0F) * (0.045 + random.nextDouble() * 0.025) * (1.0 - 0.05 * this.surgeAge);
                float big = mistBig * (0.85F + random.nextFloat() * 0.4F);
                minecraft.particleEngine.add(new SprayParticle(this.level, sx, this.surface + 0.35 + random.nextDouble() * big * 1.1, sz,
                    Math.cos(angle) * speed, 0.035 + random.nextDouble() * 0.03, Math.sin(angle) * speed, 65 + random.nextInt(45), big * 0.65F,
                    big * 1.6F, 0.07F, 0.945, 0.0025, this.foam, 0.0F));
            }
            int patches = BlastEffects.count(random, (12.0F + Math.min(this.size, 36.0F) * 0.25F) * share);
            for (int i = 0; i < patches; i++) {
                double angle = random.nextDouble() * Math.PI * 2.0;
                double out = baseRadius * (0.20 + Math.sqrt(random.nextDouble()) * (0.75 + 0.08 * this.surgeAge));
                double fx = this.x + Math.cos(angle) * out;
                double fz = this.z + Math.sin(angle) * out;
                if (Solids.blocks(this.level, fx, this.surface - 0.1, fz, Solids.Medium.WATER)) {
                    continue;
                }
                double speed = Math.min(this.size, 36.0F) * (0.022 + random.nextDouble() * 0.022);
                float big = Math.min(this.size * (0.045F + random.nextFloat() * 0.035F), 1.8F);
                minecraft.particleEngine.add(new FoamParticle(this.level, fx, this.surface, fz, Math.cos(angle) * speed, Math.sin(angle) * speed,
                    95 + random.nextInt(75), big * 0.65F, big * 1.35F, this.foam));
            }
            this.surgeAge++;
        }
        return this.surgeAge < SURGE_TICKS;
    }
}
