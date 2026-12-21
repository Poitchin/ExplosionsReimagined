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
import org.jspecify.annotations.Nullable;

/**
 * The cloud over something huge: a ring of fire and smoke that climbs, spreads, and keeps rolling, up through the middle
 * and down around the outside, drawing a stem after it. For an instant high-power blast, the cap bursts outward as the
 * initial fireball itself before lifting off and rolling into the mushroom cap. Its billows don't fly by themselves: each
 * has a place on the ring or in the stem, and goes where the cloud takes it. So it holds together, however wildly the
 * blasts under it are strewn.
 */
final class MushroomCloud {
    private static final List<MushroomCloud> CLOUDS = new ArrayList<>();
    private static final int MAX_CLOUDS = 3;
    private static final float MAX_SIZE = 48.0F;
    /** How long new billows join the cap after the last blast, and the stem, in ticks. */
    static final int CAP_FED = 10;
    private static final int STEM_FED = 110;

    private final ClientLevel level;
    private final double x;
    private final double z;
    private final double foot;
    private final float share;
    private final BlastProfile profile;
    private final Sprites.Flames flames;
    private final int smoke;
    /** True for an instant detonation where the cap IS the initial fireball; false for a multi-tick chain rising from a pile. */
    private final boolean burst;
    /** Raw explosion power (capped at {@link #MAX_SIZE}), used for burn duration scaling. */
    private float power;
    /** Current and target visual scale of the cloud, derived via {@link #cloudScale(float)}. */
    private float size;
    private float wanted;
    private int quiet;
    private int capBillows;
    private float owed;
    private int age;
    /** How far the ring has rolled, in radians. */
    private float rolled;

    private MushroomCloud(ClientLevel level, Vec3 center, float size, float share, BlastProfile profile, @Nullable Ground ground, boolean burst) {
        this.level = level;
        this.x = center.x;
        this.z = center.z;
        this.foot = center.y - 1.0;
        this.power = Math.min(size, MAX_SIZE);
        float visual = cloudScale(size);
        this.burst = burst;
        this.size = burst ? visual : visual * 0.6F;
        this.wanted = visual;
        this.share = share;
        this.profile = profile;
        this.flames = Sprites.flames(profile.fire());
        int dust = ground == null ? 0x8A7460 : ground.color();
        this.smoke = BlastEffects.mix(profile.smoke().color(), dust, profile.smoke().ground() * 0.7F);
    }

    static void clear() {
        CLOUDS.clear();
    }

    static MushroomCloud rise(Minecraft minecraft, ClientLevel level, Vec3 center, float size, BlastProfile profile,
        @Nullable Ground ground, boolean burst) {
        float share = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        if (share <= 0.0F) {
            return null;
        }
        if (CLOUDS.size() >= MAX_CLOUDS) {
            CLOUDS.removeFirst();
        }
        MushroomCloud cloud = new MushroomCloud(level, center, size, share, profile, ground, burst);
        CLOUDS.add(cloud);
        return cloud;
    }

    /** @param size the size of all that has gone off so far; @param quiet ticks since the last of it */
    void feed(float size, int quiet) {
        this.power = Math.min(size, MAX_SIZE);
        this.wanted = cloudScale(size);
        if (quiet == 0) {
            this.quiet = 0;
        }
    }

    /**
     * Maps explosion power ({@link Chain#BIG}..{@link #MAX_SIZE}) to the cloud's visual scale so a power-12 mushroom
     * cloud starts unmistakably larger than a power-11 non-cloud plume while staying 1:1 at power 32 and scaling smoothly
     * up to power 48.
     */
    static float cloudScale(float power) {
        float capped = Math.min(power, MAX_SIZE);
        if (capped <= 32.0F) {
            return 20.0F + Math.max(capped - Chain.BIG, 0.0F) * 0.60F;
        }
        return 32.0F + (capped - 32.0F) * 0.85F;
    }

    static int capTarget(float power, float share) {
        return capTargetForVisual(cloudScale(power), share);
    }

    private static int capTargetForVisual(float visual, float share) {
        return (int) ((60.0F + visual * 4.5F) * Math.min(share, 1.5F));
    }

    /** Softens individual billow quad size above power 24 so giant clouds stay detailed up close without shrinking the cloud. */
    static float billowScale(float size) {
        return size <= 24.0F ? size : 24.0F + (size - 24.0F) * 0.65F;
    }

    /** Enough per tick that even a single big blast fills its cap before {@link #CAP_FED} runs out. */
    static int capSpawnRate(int target) {
        int ticks = CAP_FED - 1;
        return Math.max(9, (target + ticks - 1) / ticks);
    }

    /** Scales fireball burn duration with cloud power: quicker cooling near power 12, longer incandescent glow on huge blasts. */
    static float burnScale(float size) {
        float t = Math.clamp((Math.min(size, MAX_SIZE) - Chain.BIG) / (32.0F - Chain.BIG), 0.0F, 1.5F);
        return 0.65F + 0.35F * t;
    }

    /** Fast explosive expansion of an instant fireball, 0..1 (reaches ~79% by tick 5). */
    static float burstProgress(float age) {
        return 1.0F - (float) Math.exp(-age / 3.2F);
    }

    /** How far the cloud has unfolded into its rolling torus, 0..1. */
    static float opened(float age) {
        return 1.0F - (float) Math.exp(-age / 45.0F);
    }

    /** Outer horizontal reach of the cap torus (ring + tube) for a given explosion power, age, and launch mode. */
    static float capReach(float power, float age, boolean burst) {
        return ringFor(power, age, burst) + tubeFor(power, age, burst);
    }

    static float heightFor(float power, float age, boolean burst) {
        return heightForVisual(cloudScale(power), age, burst);
    }

    static float ringFor(float power, float age, boolean burst) {
        return ringForVisual(cloudScale(power), age, burst);
    }

    static float tubeFor(float power, float age, boolean burst) {
        return tubeForVisual(cloudScale(power), age, burst);
    }

    private static float heightForVisual(float visual, float age, boolean burst) {
        float base = burst ? 0.12F + 0.18F * burstProgress(age) : 0.30F;
        return visual * (base + 1.15F * (1.0F - (float) Math.exp(-age / 60.0F)) + 0.0006F * age);
    }

    private static float ringForVisual(float visual, float age, boolean burst) {
        float open = opened(age);
        if (burst) {
            return visual * (0.04F * burstProgress(age) + 0.33F * open + 0.0004F * age);
        }
        return visual * (0.08F + 0.29F * open + 0.0004F * age);
    }

    private static float tubeForVisual(float visual, float age, boolean burst) {
        float open = opened(age);
        if (burst) {
            return visual * (0.12F + 0.25F * burstProgress(age) + 0.02F * open);
        }
        return visual * (0.15F + 0.19F * open);
    }

    static int capFireTicks(RandomSource random, float size, BlastProfile profile) {
        if (profile.fire().amount() <= 0.0F) {
            return 0;
        }
        return Math.max((int) ((30 + random.nextInt(50)) * burnScale(size) * profile.fire().burn()), 1);
    }

    static int stemFireTicks(RandomSource random, int quiet, BlastProfile profile) {
        if (profile.fire().amount() <= 0.0F || quiet >= 20) {
            return 0;
        }
        float heat = 1.0F - quiet / 20.0F;
        return (int) ((8 + random.nextInt(16)) * heat * profile.fire().burn());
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
            int most = capTargetForVisual(this.wanted, this.share);
            // An instant detonation spawns its full initial fireball cap right on tick 1 so it expands as one mass.
            int rate = this.burst && this.age == 1 ? most : capSpawnRate(most);
            for (int i = 0; i < rate && this.capBillows < most; i++) {
                this.capBillows++;
                minecraft.particleEngine.add(new Billow(this, random, false));
            }
        }
        if (this.quiet < STEM_FED) {
            this.owed += 4.0F * Math.min(this.share, 1.5F) * (1.0F - (float) this.quiet / STEM_FED);
            for (; this.owed >= 1.0F; this.owed--) {
                minecraft.particleEngine.add(new Billow(this, random, true));
            }
        }
        int lingerTicks = Math.max(1, (int) Math.ceil(260.0F * this.profile.smoke().linger()));
        return this.age < 700 && this.quiet < STEM_FED + lingerTicks;
    }

    /** The middle of the ring, above the foot. */
    private float height(float age) {
        return heightForVisual(this.size, age, this.burst);
    }

    private float ring(float age) {
        return ringForVisual(this.size, age, this.burst);
    }

    /** Half the thickness of the ring (or initial fireball radius before the ring opens). */
    private float tube(float age) {
        return tubeForVisual(this.size, age, this.burst);
    }

    private static final class Billow extends PuffParticle {
        /** Distinct integer: ParticleLimit is a record, so equal values share a bucket in ParticleEngine. */
        private static final Optional<ParticleLimit> LIMIT = Optional.of(new ParticleLimit(1402));

        private final MushroomCloud cloud;
        private final boolean stem;
        private final float around;
        private final float start;
        private final float deep;
        private final float big;
        private float risen;

        Billow(MushroomCloud cloud, RandomSource random, boolean stem) {
            super(cloud.level, cloud.x, cloud.foot, cloud.z, 0.0, 0.0, 0.0, cloud.flames,
                stem ? stemFireTicks(random, cloud.quiet, cloud.profile) : capFireTicks(random, cloud.power, cloud.profile),
                (int) ((stem ? 170 + random.nextInt(90) : 210 + random.nextInt(130)) * cloud.profile.smoke().linger()),
                1.0F, 1.0F, 1.0F, 1.0, 0.0, cloud.smoke);
            this.cloud = cloud;
            this.stem = stem;
            this.around = random.nextFloat() * Mth.TWO_PI;
            this.start = random.nextFloat() * Mth.TWO_PI;
            // Mostly near the skin, where it is seen; a burst fireball fills slightly deeper into its core.
            float skin = cloud.burst ? 0.20F : 0.35F;
            this.deep = stem ? (float) Math.sqrt(random.nextFloat()) : skin + (1.0F - skin) * (float) Math.sqrt(random.nextFloat());
            this.big = 0.75F + random.nextFloat() * 0.5F;
            // While the cap first lifts off, seed the stem along the column so it stays attached from the start.
            this.risen = stem && cloud.age < 20 ? random.nextFloat() * 0.65F : 0.0F;
            this.follow();
            if (cloud.burst && !stem && cloud.age <= 1) {
                double originY = cloud.foot + cloud.size * 0.12;
                this.xo = Mth.lerp(0.35, cloud.x, this.x);
                this.yo = Mth.lerp(0.35, originY, this.y);
                this.zo = Mth.lerp(0.35, cloud.z, this.z);
            } else {
                this.xo = this.x;
                this.yo = this.y;
                this.zo = this.z;
            }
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
                this.risen = Math.min(this.risen + 0.011F + 0.018F * (1.0F - this.risen), 1.0F);
                // Wide at the foot, drawn in at the waist, and flaring smoothly into the underside of the cap.
                float r = this.risen;
                float waist = 0.12F + 0.17F * (1.0F - r) * (1.0F - r) + 0.11F * r * r;
                out = c.size * waist * this.deep;
                up = c.height(c.age) * r;
            } else {
                float turn = this.start - c.rolled;
                float tube = c.tube(c.age) * this.deep;
                // Allowing signed radius lets the torus start as a true 3D fireball sphere while ring < tube
                // instead of piling inner billows onto the center axis, then open seamlessly into a ring.
                out = c.ring(c.age) + tube * Mth.cos(turn);
                up = c.height(c.age) + tube * 0.85F * Mth.sin(turn);
            }
            this.setPos(c.x + Mth.cos(this.around) * out, c.foot + up, c.z + Mth.sin(this.around) * out);
        }

        @Override
        public float getQuadSize(float partialTick) {
            boolean burstCap = this.cloud.burst && !this.stem;
            float grown = Math.min((this.age + partialTick) / (burstCap ? 4.0F : 8.0F), 1.0F);
            float swell = burstCap ? 0.50F + 0.50F * grown : 0.35F + 0.65F * grown;
            float open = opened(this.cloud.age);
            float spread = this.stem ? 0.095F : burstCap ? 0.135F + 0.045F * open : 0.11F + 0.07F * open;
            return this.big * swell * billowScale(this.cloud.size) * spread;
        }

        @Override
        public Optional<ParticleLimit> getParticleLimit() {
            return LIMIT;
        }
    }
}
