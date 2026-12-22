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
    /** Clouds still growing. Past this the oldest stops, and only drifts on until its smoke has gone. */
    private static final int MAX_CLOUDS = 3;
    private static final float MAX_SIZE = 48.0F;
    /** How long new billows join the cap after the last blast, and the stem, in ticks. */
    static final int CAP_FED = 10;
    static final int STEM_FED = 110;
    /** While the cap lifts off, in ticks, the stem forms along its whole length, and gets twice as much, so no gap opens. */
    private static final int LIFTOFF = 20;
    /** How long worn out billows in the cap are still replaced after the last blast, in ticks. */
    private static final int CAP_KEPT = 60;
    /** However long the blasts go on, one cloud takes in no more after this, in ticks. */
    private static final int MAX_AGE = 700;
    /** The longest a billow lasts, in ticks, before the profile's linger. */
    private static final int BILLOW_LIFE = 340;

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
    /** Billows that fill the cap now, and all it ever got. */
    private int capBillows;
    private int capMade;
    private float owed;
    private int age;
    /** Set once it takes no new billows, though those it has still follow it. */
    private boolean finished;
    /** Ticks since it last got a new billow. */
    private int unfed;
    /** How far the ring has rolled, in radians. */
    private float rolled;
    /** Where on the ring, and around its tube, the first billow of the cap sits. The rest follow from it, see {@link #spread}. */
    private final float firstAround;
    private final float firstStart;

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
        this.firstAround = level.getRandom().nextFloat();
        this.firstStart = level.getRandom().nextFloat();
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
        // Never dropped while it has smoke in the air: its billows go only where it takes them, and would hang still.
        List<MushroomCloud> growing = CLOUDS.stream().filter(cloud -> !cloud.finished).toList();
        if (growing.size() >= MAX_CLOUDS) {
            growing.getFirst().finished = true;
        }
        MushroomCloud cloud = new MushroomCloud(level, center, size, share, profile, ground, burst);
        CLOUDS.add(cloud);
        return cloud;
    }

    /** Whether it is too old to stand for blasts still going off under it. */
    boolean isSpent() {
        return this.age >= MAX_AGE;
    }

    /** Whether a cloud has to be kept: as long as it grows, and then until the last billow it got has gone. */
    static boolean lasts(boolean finished, int unfed, float linger) {
        return !finished || unfed <= Math.ceil(BILLOW_LIFE * linger);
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
     * cloud starts a step larger than a power-11 non-cloud plume while staying 1:1 at power 32 and scaling smoothly up to
     * power 48. The smallest clouds are held back a little, less and less up to power 20, to keep that step small.
     */
    static float cloudScale(float power) {
        float capped = Math.min(power, MAX_SIZE);
        if (capped <= 32.0F) {
            float over = Math.max(capped - Chain.BIG, 0.0F);
            float small = Math.max(1.0F - over / 8.0F, 0.0F);
            return (20.0F + over * 0.60F) * (1.0F - 0.10F * small * small);
        }
        return 32.0F + (capped - 32.0F) * 0.85F;
    }

    static int capTarget(float power, float share) {
        return capTargetForVisual(cloudScale(power), share);
    }

    private static int capTargetForVisual(float visual, float share) {
        return (int) ((72.0F + visual * 5.4F) * Math.min(share, 1.5F));
    }

    /** The angle around the ring of the cap's nth billow, in radians. */
    static float aroundFor(int n, float first) {
        return spread(n, 0.7548776662466927, first);
    }

    /** The angle around the ring's tube of the cap's nth billow, in radians, before the ring rolls. */
    static float startFor(int n, float first) {
        return spread(n, 0.5698402909980532, first);
    }

    /**
     * Spreads the cap's billows evenly over it, however many there are: at random they clump, and leave holes to see the
     * sky through that open wider as the cap grows. With these two steps (the R2 sequence) each new billow lands in the
     * widest gap the others left.
     */
    private static float spread(int n, double step, float first) {
        return (float) ((first + n * step) % 1.0) * Mth.TWO_PI;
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

    /** How strongly the stem is still drawn up, 1 down to almost nothing: with less to feed it, it slows instead of running dry. */
    static float draft(int quiet) {
        return Math.max(1.0F - (float) quiet / STEM_FED, 0.05F);
    }

    /** Where in the stem a billow is a tick later, 0 at the foot and 1 in the cap. */
    static float drawnUp(float risen, int quiet) {
        return Math.min(risen + (0.011F + 0.018F * (1.0F - risen)) * draft(quiet), 1.0F);
    }

    static void tickAll(Minecraft minecraft) {
        CLOUDS.removeIf(cloud -> !cloud.tick(minecraft));
    }

    private boolean tick(Minecraft minecraft) {
        this.age++;
        this.quiet++;
        this.unfed++;
        this.finished |= this.age >= MAX_AGE || this.quiet >= STEM_FED;
        this.size += (this.wanted - this.size) * 0.07F;
        this.rolled += 0.012F + 0.10F * (float) Math.exp(-this.age / 70.0);
        RandomSource random = this.level.getRandom();
        int most = capTargetForVisual(this.wanted, this.share);
        // Once it has had them all, only what a long chain wears out is made up for.
        if (!this.finished && this.quiet < (this.capMade < most ? CAP_FED : CAP_KEPT)) {
            // An instant detonation spawns its full initial fireball cap right on tick 1 so it expands as one mass.
            int rate = this.burst && this.age == 1 ? most : capSpawnRate(most);
            for (int i = 0; i < rate && this.capBillows < most; i++) {
                this.unfed = 0;
                minecraft.particleEngine.add(new Billow(this, random, false, this.capMade >= most));
                this.capBillows++;
                this.capMade++;
            }
        }
        if (!this.finished) {
            this.owed += (this.age < LIFTOFF ? 8.0F : 4.0F) * Math.min(this.share, 1.5F) * (1.0F - (float) this.quiet / STEM_FED);
            for (; this.owed >= 1.0F; this.owed--) {
                this.unfed = 0;
                minecraft.particleEngine.add(new Billow(this, random, true, false));
            }
        }
        return lasts(this.finished, this.unfed, this.profile.smoke().linger());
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
        /** Takes the place of one worn out: smoke from the start, and it swells slowly so it doesn't pop up. */
        private final boolean spare;
        private final float around;
        private final float start;
        private final float deep;
        private final float big;
        private float risen;
        /** Whether it still fills its place in the cap. Once it is well frayed, another may take over. */
        private boolean counted;

        Billow(MushroomCloud cloud, RandomSource random, boolean stem, boolean spare) {
            super(cloud.level, cloud.x, cloud.foot, cloud.z, 0.0, 0.0, 0.0, cloud.flames,
                stem ? stemFireTicks(random, cloud.quiet, cloud.profile) : spare ? 0 : capFireTicks(random, cloud.power, cloud.profile),
                // What joins the stem late has less time left, so that it goes when the cap does.
                (int) ((210 + random.nextInt(130) - (stem ? cloud.quiet : 0)) * cloud.profile.smoke().linger()),
                1.0F, 1.0F, 1.0F, 1.0, 0.0, cloud.smoke);
            this.cloud = cloud;
            this.stem = stem;
            this.spare = spare;
            this.counted = !stem;
            this.around = stem ? random.nextFloat() * Mth.TWO_PI : aroundFor(cloud.capMade, cloud.firstAround);
            this.start = stem ? random.nextFloat() * Mth.TWO_PI : startFor(cloud.capMade, cloud.firstStart);
            // Mostly near the skin, where it is seen; a burst fireball fills slightly deeper into its core.
            float skin = cloud.burst ? 0.20F : 0.35F;
            this.deep = stem ? (float) Math.sqrt(random.nextFloat()) : skin + (1.0F - skin) * (float) Math.sqrt(random.nextFloat());
            this.big = 0.75F + random.nextFloat() * 0.5F;
            // While the cap first lifts off, seed the stem along the column so it stays attached from the start.
            this.risen = stem && cloud.age < LIFTOFF ? random.nextFloat() * 0.65F : 0.0F;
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
            if (this.counted && this.age > this.lifetime * 0.65F) {
                this.counted = false;
                this.cloud.capBillows--;
            }
            if (this.stem && this.risen >= 1.0F && this.cloud.quiet < CAP_FED) {
                // It is inside the cap, and more comes after it: it wears twice as fast, or a long chain piles them up there.
                this.age++;
            }
            this.follow();
        }

        private void follow() {
            MushroomCloud c = this.cloud;
            float out;
            float up;
            if (this.stem) {
                this.risen = drawnUp(this.risen, c.quiet);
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
            float grown = Math.min((this.age + partialTick) / (this.spare ? 30.0F : burstCap ? 4.0F : 8.0F), 1.0F);
            float swell = this.spare ? grown : burstCap ? 0.50F + 0.50F * grown : 0.35F + 0.65F * grown;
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
