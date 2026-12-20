package com.github.poitchin.explosionsreimagined.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * The cloud over something huge: a ring of fire and smoke that climbs, spreads, and keeps rolling, up through the middle
 * and down around the outside, drawing a stem after it. Its billows don't fly by themselves: each has a place on the ring
 * or in the stem, and goes where the cloud takes it. So it holds together, however wildly the blasts under it are strewn.
 */
final class MushroomCloud {
    private static final List<MushroomCloud> CLOUDS = new ArrayList<>();
    private static final int MAX_CLOUDS = 3;
    /** How long new billows join the cap after the last blast, and the stem, in ticks. */
    private static final int CAP_FED = 10;
    private static final int STEM_FED = 110;

    private final ClientLevel level;
    private final double x;
    private final double z;
    private final double foot;
    private final float share;
    private final BlastProfile profile;
    private final Sprites.Flames flames;
    private final int smoke;
    private float size;
    private float wanted;
    private int quiet;
    private int capBillows;
    private float owed;
    private int age;
    /** How far the ring has rolled, in radians. */
    private float rolled;

    private MushroomCloud(ClientLevel level, Vec3 center, float size, float share, BlastProfile profile) {
        this.level = level;
        this.x = center.x;
        this.z = center.z;
        this.foot = center.y - 1.0;
        this.size = size * 0.6F;
        this.wanted = size;
        this.share = share;
        this.profile = profile;
        this.flames = Sprites.flames(profile.fire());
        this.smoke = BlastEffects.mix(profile.smoke().color(), 0x8A7460, profile.smoke().ground() * 0.7F);
    }

    static void clear() {
        CLOUDS.clear();
    }

    static MushroomCloud rise(Minecraft minecraft, ClientLevel level, Vec3 center, float size, BlastProfile profile) {
        float share = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        if (share <= 0.0F || CLOUDS.size() >= MAX_CLOUDS) {
            return null;
        }
        MushroomCloud cloud = new MushroomCloud(level, center, size, share, profile);
        CLOUDS.add(cloud);
        return cloud;
    }

    /** @param size the size of all that has gone off so far; @param quiet ticks since the last of it */
    void feed(float size, int quiet) {
        this.wanted = Math.min(size, 48.0F);
        this.quiet = quiet;
    }

    static void tickAll(Minecraft minecraft) {
        CLOUDS.removeIf(cloud -> !cloud.tick(minecraft));
    }

    private boolean tick(Minecraft minecraft) {
        this.age++;
        this.quiet++;
        this.size += (this.wanted - this.size) * 0.07F;
        this.rolled += 0.012F + 0.10F * (float) Math.exp(-this.age / 70.0);
        RandomSource random = this.level.getRandom();
        if (this.quiet < CAP_FED) {
            int most = (int) ((60.0F + this.wanted * 4.0F) * Math.min(this.share, 1.5F));
            for (int i = 0; i < 9 && this.capBillows < most; i++) {
                this.capBillows++;
                minecraft.particleEngine.add(new Billow(this, random, false));
            }
        }
        if (this.quiet < STEM_FED) {
            this.owed += 2.8F * Math.min(this.share, 1.5F) * (1.0F - (float) this.quiet / STEM_FED);
            for (; this.owed >= 1.0F; this.owed--) {
                minecraft.particleEngine.add(new Billow(this, random, true));
            }
        }
        return this.age < 700;
    }

    /** How far it has unfolded, 0..1. */
    private float opened(float age) {
        return 1.0F - (float) Math.exp(-age / 45.0F);
    }

    /** The middle of the ring, above the foot. */
    private float height(float age) {
        return this.size * (0.30F + 1.15F * (1.0F - (float) Math.exp(-age / 60.0F)) + 0.0006F * age);
    }

    private float ring(float age) {
        return this.size * (0.08F + 0.29F * this.opened(age) + 0.0004F * age);
    }

    /** Half the thickness of the ring. */
    private float tube(float age) {
        return this.size * (0.15F + 0.19F * this.opened(age));
    }

    private static final class Billow extends PuffParticle {
        /** Distinct integer: ParticleLimit is a record, so equal values share a bucket in ParticleEngine. */
        private static final Optional<ParticleLimit> LIMIT = Optional.of(new ParticleLimit(902));

        private final MushroomCloud cloud;
        private final boolean stem;
        private final float around;
        private final float start;
        private final float deep;
        private final float big;
        private float risen;

        Billow(MushroomCloud cloud, RandomSource random, boolean stem) {
            super(cloud.level, cloud.x, cloud.foot, cloud.z, 0.0, 0.0, 0.0, cloud.flames,
                (int) ((stem ? 8 + random.nextInt(16) : 30 + random.nextInt(50)) * cloud.profile.fire().burn()),
                (int) ((stem ? 170 + random.nextInt(90) : 210 + random.nextInt(130)) * cloud.profile.smoke().linger()),
                1.0F, 1.0F, 1.0F, 1.0, 0.0, cloud.smoke);
            this.cloud = cloud;
            this.stem = stem;
            this.around = random.nextFloat() * Mth.TWO_PI;
            this.start = random.nextFloat() * Mth.TWO_PI;
            // Mostly near the skin, where it is seen.
            this.deep = stem ? (float) Math.sqrt(random.nextFloat()) : 0.35F + 0.65F * (float) Math.sqrt(random.nextFloat());
            this.big = 0.75F + random.nextFloat() * 0.5F;
            this.follow();
            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;
        }

        @Override
        protected void drift() {
            this.follow();
        }

        private void follow() {
            MushroomCloud c = this.cloud;
            float out;
            float up;
            if (this.stem) {
                this.risen += 0.005F + 0.011F * (1.0F - this.risen);
                // Wide at the foot, drawn in at the waist, and opening into the cap.
                float waist = 0.13F + 0.16F * (1.0F - this.risen) * (1.0F - this.risen) + 0.05F * this.risen;
                out = c.size * waist * this.deep;
                up = c.height(c.age) * Math.min(this.risen, 1.0F);
            } else {
                float turn = this.start - c.rolled;
                float tube = c.tube(c.age) * this.deep;
                out = Math.max(c.ring(c.age) + tube * Mth.cos(turn), 0.0F);
                up = c.height(c.age) + tube * 0.85F * Mth.sin(turn);
            }
            this.setPos(c.x + Mth.cos(this.around) * out, c.foot + up, c.z + Mth.sin(this.around) * out);
        }

        @Override
        public float getQuadSize(float partialTick) {
            float grown = Math.min((this.age + partialTick) / 8.0F, 1.0F);
            return this.big * (0.35F + 0.65F * grown) * this.cloud.size * (this.stem ? 0.095F : 0.11F + 0.07F * this.cloud.opened(this.cloud.age));
        }

        @Override
        public Optional<ParticleLimit> getParticleLimit() {
            return LIMIT;
        }
    }
}
