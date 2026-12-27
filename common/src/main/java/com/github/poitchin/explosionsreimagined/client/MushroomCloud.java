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
 * blasts under it are strewn. Eddies stir them a little on the way.
 */
final class MushroomCloud {
    private static final List<MushroomCloud> CLOUDS = new ArrayList<>();
    /** Clouds still growing. Past this the quietest stops, and only drifts on until its smoke has gone. */
    private static final int MAX_CLOUDS = 3;
    /** How long new billows join the cap after the last blast, and the stem, in ticks. */
    static final int CAP_FED = 10;
    static final int STEM_FED = 110;
    /**
     * How long after the last blast the crater starts to smoke, in ticks, and when that rises by itself: there is little left
     * for the stem to draw up then.
     */
    static final int SMOKES = 8;
    static final int SMOULDERS = 100;
    /**
     * How many billows the stem starts with. They shoot up from the crater's floor together, each to its own place, so that
     * the stem is whole while the cloud is still low. After that new ones only come up from the foot at the stem's own pace.
     * The first of those get up into the cap before the stem slows down, so no gap shows above them.
     */
    private static final int WHOLE_STEM = 100;
    /**
     * How long those take to get to their places, in ticks, and how much of that they gather speed for. After that they slow
     * down evenly: were it quicker, they would shoot into the cap and all but stop there.
     */
    static final int SHOOT_UP = 24;
    static final int GATHER = 4;
    /** How long the top ones take to reach the fireball, about, in ticks. They catch fire only there, and burn that much longer. */
    static final int REACH_FIRE = 7;
    /** How high in the stem its heat begins, 0..1. */
    private static final float HOT = 0.4F;
    /** How long worn out billows in the cap are still replaced after the last blast, in ticks. */
    private static final int CAP_KEPT = 60;
    /** However long the blasts go on, one cloud takes in no more after this, in ticks. */
    private static final int MAX_AGE = 700;
    /** How far eddies push the smoke about, next to the thickness of the ring, and how long they take to get going, in ticks. */
    private static final float CHURN = 0.16F;
    private static final float CHURNS_AFTER = 5.0F;
    private static final float CHURN_RAMP = 30.0F;
    /** How much faster those eddies turn than the ones in a smaller fireball. */
    private static final float CHURN_PACE = 1.7F;
    /** How far the cap reaches once it has opened, about, next to the size of the cloud. */
    private static final float CAP_RADIUS = 0.7F;

    private final ClientLevel level;
    private final double x;
    private final double z;
    private final double foot;
    /** The height of the land or water under the blast, see {@link Ground#floor}. */
    private final double floor;
    /** How much of a part the ground has in it, 0..1. Up in the air it has no stem, and climbs more slowly. */
    private float nearGround;
    private final float share;
    private final BlastProfile profile;
    private final Sprites.Flames flames;
    private final int smoke;
    private final int dust;
    /** What the stem is made of at its foot: mostly dust drawn up from the ground. Higher up it takes on the cap's smoke. */
    private final int stemDust;
    /** True for an instant detonation where the cap IS the initial fireball; false for a multi-tick chain rising from a pile. */
    private final boolean burst;
    /** Raw explosion power (capped at {@link Chain#MAX_SIZE}), used for burn duration scaling. */
    private float power;
    /** Current and target visual scale of the cloud, derived via {@link #cloudScale(float)}. */
    private float size;
    private float wanted;
    private int quiet;
    /** The smoke of its crater, once it gives any off. */
    private BlastEffects.@Nullable Smoulder crater;
    /** The billows that fill the cap now, and how many it ever got. */
    private final List<Billow> cap = new ArrayList<>();
    private int capMade;
    private float owed;
    private int age;
    /** Set once it takes no new billows, though those it has still follow it. */
    private boolean finished;
    /** How old it is when the last of its billows goes. */
    private int emptyAt;
    /** How far the ring has rolled, in radians. */
    private float rolled;
    /** Where on the ring, and around its tube, the first billow of the cap sits. The rest follow from it, see {@link #spread}. */
    private final float firstAround;
    private final float firstStart;
    /** Where the eddies in it lie, see {@link Roll#churned}: no two clouds churn alike. */
    private final double[] eddies;

    private MushroomCloud(ClientLevel level, Vec3 center, float size, float share, BlastProfile profile, @Nullable Ground ground, double floor, boolean burst) {
        this.level = level;
        this.x = center.x;
        this.z = center.z;
        this.foot = center.y - 1.0;
        this.floor = floor;
        this.power = Math.min(size, Chain.MAX_SIZE);
        this.nearGround = this.nearGroundNow();
        float visual = cloudScale(size);
        this.burst = burst;
        this.size = burst ? visual : visual * 0.6F;
        this.wanted = visual;
        this.share = share;
        this.profile = profile;
        this.flames = Sprites.flames(profile.fire());
        this.dust = ground == null ? 0x8A7460 : ground.color();
        this.smoke = BlastEffects.mix(profile.smoke().color(), this.dust, profile.smoke().ground() * 0.7F * this.nearGround);
        this.stemDust = BlastEffects.mix(profile.smoke().color(), this.dust, stemGround(profile) * this.nearGround);
        this.firstAround = level.getRandom().nextFloat();
        this.firstStart = level.getRandom().nextFloat();
        this.eddies = new double[] {level.getRandom().nextDouble() * Math.TAU, level.getRandom().nextDouble() * Math.TAU, level.getRandom().nextDouble() * Math.TAU};
    }

    private float nearGroundNow() {
        return Ground.near(this.foot + 1.0 - this.floor, this.power);
    }

    /**
     * How far down the stem of a blast at this height may stand: in the crater it digs in the ground under it.
     *
     * @param floor the height of the ground, see {@link Ground#floor}
     */
    static double lowest(double y, double floor, float power) {
        return Double.isNaN(floor) ? y : Math.min(floor, y) - craterDepth(power);
    }

    /**
     * How wide a stem is, and its billows, next to that of a huge blast on the ground, for its height. The smaller the blast,
     * the more slender; and up in the air more so.
     */
    static float stemWidth(float power, float nearGround) {
        return Mth.lerp(Math.clamp((power - 8.0F) / 24.0F, 0.0F, 1.0F), 0.6F, 1.0F) * Mth.lerp(nearGround, 0.5F, 1.0F);
    }

    /** A little deeper than a blast of this power digs in soft ground, so that a stem never pours on down into a cave below. */
    static double craterDepth(float power) {
        return 3.0 + 0.4 * Math.min(power, Chain.MAX_SIZE);
    }

    /** How much of the way down to the crater's floor a billow of the stem still is, by how high in it, 0..1. */
    static float sunk(float risen) {
        return (1.0F - risen) * (1.0F - risen);
    }

    static void clear() {
        CLOUDS.clear();
    }

    /** A new cloud, or null if smoke is turned off. */
    static @Nullable MushroomCloud rise(Minecraft minecraft, ClientLevel level, Vec3 center, float size, BlastProfile profile,
        @Nullable Ground ground, double floor, boolean burst) {
        float share = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        if (share <= 0.0F) {
            return null;
        }
        // Never dropped while it has smoke in the air: its billows go only where it takes them, and would hang still.
        List<MushroomCloud> growing = CLOUDS.stream().filter(cloud -> !cloud.finished).toList();
        if (growing.size() >= MAX_CLOUDS) {
            Chain.quietest(growing, cloud -> cloud.quiet).finished = true;
        }
        MushroomCloud cloud = new MushroomCloud(level, center, size, share, profile, ground, floor, burst);
        CLOUDS.add(cloud);
        return cloud;
    }

    /** Whether it no longer stands for blasts still going off under it: it is too old, or made way for another. */
    boolean isFinished() {
        return this.finished;
    }

    /** Whether a cloud has to be kept: as long as it grows, and then until its last billow has gone. */
    static boolean lasts(boolean finished, int age, int emptyAt) {
        return !finished || age <= emptyAt;
    }

    /** @param size the size of all that has gone off so far; @param quiet ticks since the last of it */
    void feed(float size, int quiet) {
        this.power = Math.min(size, Chain.MAX_SIZE);
        this.wanted = cloudScale(size);
        if (quiet == 0) {
            this.quiet = 0;
        }
    }

    /**
     * Maps explosion power ({@link Chain#BIG}..{@link Chain#MAX_SIZE}) to the cloud's visual scale so a power-12 mushroom
     * cloud starts a step larger than a power-11 non-cloud plume while staying 1:1 at power 32 and scaling smoothly up to
     * power 48. The smallest clouds are held back a little, less and less up to power 20, to keep that step small.
     */
    static float cloudScale(float power) {
        float capped = Math.min(power, Chain.MAX_SIZE);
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
        float t = Math.clamp((Math.min(size, Chain.MAX_SIZE) - Chain.BIG) / (32.0F - Chain.BIG), 0.0F, 1.5F);
        return 0.65F + 0.35F * t;
    }

    /** How long the smoke stays, next to that of a cloud of power 24: the bigger the cloud, the longer. */
    static float lingerScale(float power) {
        return (float) Math.pow(Math.min(power, Chain.MAX_SIZE) / 24.0F, 0.42);
    }

    /** How tall the ring's tube is next to its width. Flattened by the climb, which there is less of up in the air. */
    static float flattened(float nearGround) {
        return Mth.lerp(nearGround, 1.0F, 0.85F);
    }

    /**
     * How high above the foot the inside of the fireball begins, a little above its underside.
     *
     * @param height the middle of the ring; @param tube half its thickness
     */
    static float inside(float height, float tube, float nearGround) {
        return height - 0.75F * tube * flattened(nearGround);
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

    static float heightFor(float power, float age, boolean burst, float nearGround) {
        return heightForVisual(cloudScale(power), age, burst, nearGround);
    }

    static float ringFor(float power, float age, boolean burst) {
        return ringForVisual(cloudScale(power), age, burst);
    }

    static float tubeFor(float power, float age, boolean burst) {
        return tubeForVisual(cloudScale(power), age, burst);
    }

    private static float heightForVisual(float visual, float age, boolean burst, float nearGround) {
        // On the ground a blast can only go up. In the air it swells round its own middle, and then drifts up more slowly.
        float base = burst ? Mth.lerp(nearGround, 0.05F, 0.12F) + Mth.lerp(nearGround, 0.03F, 0.18F) * burstProgress(age) : Mth.lerp(nearGround, 0.08F, 0.30F);
        return visual * (base + Mth.lerp(nearGround, 0.55F, 1.15F) * (1.0F - (float) Math.exp(-age / 60.0F)) + 0.0006F * age);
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

    /** How far the eddies push a billow at most, about, in blocks. Not at first, as the fireball bursts out in one piece. */
    static float churn(int age, float tube) {
        return CHURN * tube * Math.clamp((age - CHURNS_AFTER) / CHURN_RAMP, 0.0F, 1.0F);
    }

    /**
     * How wide the stem is, by how high in it: spread wide over the crater at the foot, where air rushes in from all around,
     * drawn in at the waist, and flaring smoothly into the underside of the cap.
     */
    static float waist(float risen) {
        float low = 1.0F - risen;
        return 0.05F + 0.52F * low * low + 0.17F * risen * risen;
    }

    /** How big a billow of the stem is next to one at the top, by how high in it: bigger at the foot, which has more to fill. */
    static float stemBillow(float risen) {
        return 1.0F + 0.45F * (1.0F - risen) * (1.0F - risen);
    }

    /** How long a billow of the stem burns, in ticks, by how high in it its place is at first. What joins at the foot never does. */
    static int stemFireTicks(RandomSource random, float risen, BlastProfile profile) {
        if (profile.fire().amount() <= 0.0F) {
            return 0;
        }
        return (int) ((8 + random.nextInt(16)) * stemHeat(risen) * profile.fire().burn());
    }

    /** How old a billow of the stem is when its fire goes out, in ticks, if it burns this long in the fireball. */
    static int burnsFor(int fireTicks) {
        return fireTicks > 0 ? fireTicks + REACH_FIRE : 0;
    }

    /**
     * How hot a stem is, 0..1, by how high in it. Only its top is, where it hangs on to the fireball: the rest is no part of
     * that, but dust and air drawn up after it.
     */
    static float stemHeat(float risen) {
        float up = Math.clamp((risen - HOT) / (1.0F - HOT), 0.0F, 1.0F);
        return up * up * (3.0F - 2.0F * up);
    }

    /** How much of the foot of a stem is dust from the ground, 0..1. The rest is the blast's own smoke. */
    static float stemGround(BlastProfile profile) {
        return Math.min(profile.smoke().ground() * 3.8F, 0.85F);
    }

    /** The colour of a stem by how high in it, 0..1: dust most of the way, and the smoke of the cap only close to that. */
    static int stemColor(int dust, int smoke, float risen) {
        return BlastEffects.mix(dust, smoke, risen * risen * risen);
    }

    /** How strongly the stem is still drawn up, 1 down to almost nothing: with less to feed it, it slows instead of running dry. */
    static float draft(int quiet) {
        return Math.max(1.0F - (float) quiet / STEM_FED, 0.05F);
    }

    /** How far the ring rolls in a tick, in radians: briskly at first, then ever slower. */
    static float rolling(int age) {
        return 0.012F + 0.10F * (float) Math.exp(-age / 70.0);
    }

    /**
     * Where in the stem a billow is a tick later, 0 at the foot and 1 in the cap. It gathers speed on the way, so they are
     * closest together at the foot, and fill the crater there, without some having to hang back while others race past.
     *
     * @param pace how fast it is next to the others
     */
    static float drawnUp(float risen, int quiet, float pace) {
        return Math.min(risen + (0.013F + 0.007F * risen) * draft(quiet) * pace, 1.0F);
    }

    /** As {@link #drawnUp}, over the first few ticks of a stem. */
    static float drawnUpFor(int ticks, float risen) {
        for (int quiet = 1; quiet <= ticks; quiet++) {
            risen = drawnUp(risen, quiet, 1.0F);
        }
        return risen;
    }

    /** How much of the way from the foot to its place in the stem a new billow has shot up, 0..1. */
    static float shotUp(int age) {
        float fastest = 2.0F / SHOOT_UP;
        if (age < GATHER) {
            return fastest * age * age / (2.0F * GATHER);
        }
        float left = Math.max(SHOOT_UP - age, 0);
        return 1.0F - fastest * left * left / (2.0F * (SHOOT_UP - GATHER));
    }

    /**
     * Whether a billow still fills its place in the cap. Once it is well frayed, another may take over; and at once if it
     * was never seen to move, as the game drops particles when there are too many.
     *
     * @param unseen ticks since it last moved
     */
    static boolean fills(int age, int lifetime, int unseen) {
        return age <= lifetime * 0.65F && unseen <= 3;
    }

    static void tickAll(Minecraft minecraft) {
        CLOUDS.removeIf(cloud -> !cloud.tick(minecraft));
    }

    private boolean tick(Minecraft minecraft) {
        this.age++;
        this.quiet++;
        this.finished |= this.age >= MAX_AGE || this.quiet >= STEM_FED;
        this.size += (this.wanted - this.size) * 0.07F;
        // The more goes off, the further down it reaches.
        this.nearGround += (this.nearGroundNow() - this.nearGround) * 0.07F;
        this.rolled += rolling(this.age);
        RandomSource random = this.level.getRandom();
        int most = capTargetForVisual(this.wanted, this.share);
        this.cap.removeIf(billow -> !billow.fills());
        // Once it has had them all, only what a long chain wears out is made up for.
        if (!this.finished && this.quiet < (this.capMade < most ? CAP_FED : CAP_KEPT)) {
            // An instant detonation spawns its full initial fireball cap right on tick 1 so it expands as one mass.
            int rate = this.burst && this.age == 1 ? most : capSpawnRate(most);
            for (int i = 0; i < rate && this.cap.size() < most; i++) {
                Billow billow = new Billow(this, random, false, this.capMade >= most, 0.0F);
                this.add(minecraft, billow);
                this.cap.add(billow);
                this.capMade++;
            }
        }
        if (this.burst && this.age == 1) {
            // Its fireball shows at once, a tick before the game would, so the cloud is that much ahead too, or it would hang still.
            this.age++;
            this.rolled += rolling(this.age);
        }
        int stemFrom = BlastEffects.STEM_DELAY + (this.burst ? 2 : 1);
        if (!this.finished && this.age >= stemFrom) {
            float full = this.nearGround * Math.min(this.share, 1.5F);
            // It makes up for the ticks it waited, or the thick of the stem stays that far behind the cap.
            int waited = this.age == stemFrom ? BlastEffects.STEM_DELAY : 0;
            int whole = waited > 0 ? Math.round(WHOLE_STEM * full) : 0;
            for (int i = 0; i < whole; i++) {
                this.add(minecraft, new Billow(this, random, true, false, drawnUpFor(waited, (i + random.nextFloat()) / whole)));
            }
            float left = 1.0F - (float) this.quiet / STEM_FED;
            float more = 5.6F * full * left * left;
            // Down in a crater the stem is longer, and takes more to fill.
            more *= 1.0F + (float) Math.min(this.below(this.x, this.z) / this.height(this.age), 1.0);
            for (int ago = waited; ago >= 0; ago--) {
                for (this.owed += more; this.owed >= 1.0F; this.owed--) {
                    this.add(minecraft, new Billow(this, random, true, false, drawnUpFor(ago, 0.0F)));
                }
            }
        }
        if (!this.finished && this.quiet == SMOKES && this.nearGround > 0.0F) {
            this.crater = BlastEffects.smoulder(this.crater, new Vec3(this.x, this.foot + 1.0, this.z), this.floor, this.power,
                this.share * this.nearGround, this.dust, this.profile, SMOULDERS - SMOKES, random);
        }
        return lasts(this.finished, this.age, this.emptyAt);
    }

    private void add(Minecraft minecraft, Billow billow) {
        if (this.burst && this.age == 1) {
            ((ParticleEngineNow) minecraft.particleEngine).explosions_reimagined$addNow(billow);
        } else {
            minecraft.particleEngine.add(billow);
        }
        this.emptyAt = Math.max(this.emptyAt, this.age + billow.getLifetime() + 2);
    }

    /** How far below the foot the ground is here: 0 where it is no lower. */
    private double below(double x, double z) {
        if (this.nearGround <= 0.0F) {
            return 0.0;
        }
        // From the power so far: a chain digs deeper as it goes on.
        double lowest = lowest(this.foot + 1.0, this.floor, this.power);
        return Math.max(this.foot - Solids.floor(this.level, x, this.foot, z, lowest), 0.0);
    }

    private float stemWidth() {
        return stemWidth(this.power, this.nearGround);
    }

    /** The middle of the ring, above the foot. */
    private float height(float age) {
        return heightForVisual(this.size, age, this.burst, this.nearGround);
    }

    private float ring(float age) {
        return ringForVisual(this.size, age, this.burst);
    }

    /** Half the thickness of the ring (or initial fireball radius before the ring opens). */
    private float tube(float age) {
        return tubeForVisual(this.size, age, this.burst);
    }

    private static final class Billow extends PuffParticle {
        /** Distinct integers: ParticleLimit is a record, so equal values share a bucket in ParticleEngine. */
        private static final Optional<ParticleLimit> STEM_LIMIT = Optional.of(new ParticleLimit(1402));
        /** Its own, or the stems of a few big blasts leave no room for the cap of the next. */
        private static final Optional<ParticleLimit> CAP_LIMIT = Optional.of(new ParticleLimit(1403));

        private final MushroomCloud cloud;
        private final boolean stem;
        /** Takes the place of one worn out: smoke from the start, and it swells slowly so it doesn't pop up. */
        private final boolean spare;
        private final float around;
        private final float start;
        private final float deep;
        private final float big;
        /** For the stem: its place in it, 0 at the foot and 1 in the cap, and how high it is so far on its way up there. */
        private float place;
        private float risen;
        /** For the stem: whether it has got up into the fireball, and whether it had before it last moved. */
        private boolean inside;
        private boolean alight;
        /** For the stem: how fast it rises. Not quite alike, or they would go up as if on a lift. */
        private final float pace;
        /** For the stem: how far below the foot it starts, on the slope of the crater right under it. */
        private final double drop;
        /** The cloud's age when it last moved. */
        private int seen;
        /** Subtle top-lit / underside-shadowed modulation as a cap billow rolls around the torus. */
        private float capShade = 1.0F;

        /** @param place for the stem: how high in it its place is at first, see {@link #shotUp} */
        Billow(MushroomCloud cloud, RandomSource random, boolean stem, boolean spare, float place) {
            super(cloud.level, cloud.x, cloud.foot, cloud.z, 0.0, 0.0, 0.0, cloud.flames,
                stem ? burnsFor((int) (stemFireTicks(random, place, cloud.profile) * cloud.nearGround)) : spare ? 0 : capFireTicks(random, cloud.power, cloud.profile),
                // What joins the stem late has less time left, so that the stem thins out alongside the cap.
                (int) (Math.max(210 + random.nextInt(130) - (stem ? Math.round(cloud.quiet * 1.25F) : 0), 70) * cloud.profile.smoke().linger()
                    * lingerScale(cloud.power)),
                1.0F, 1.0F, 1.0F, 1.0, 0.0, stem ? cloud.stemDust : cloud.smoke);
            this.cloud = cloud;
            this.stem = stem;
            this.spare = spare;
            this.pace = 0.88F + random.nextFloat() * 0.24F;
            this.seen = cloud.age;
            this.around = stem ? random.nextFloat() * Mth.TWO_PI : aroundFor(cloud.capMade, cloud.firstAround);
            this.start = stem ? random.nextFloat() * Mth.TWO_PI : startFor(cloud.capMade, cloud.firstStart);
            // Mostly near the skin, where it is seen; a burst fireball fills slightly deeper into its core.
            float skin = cloud.burst ? 0.20F : 0.35F;
            this.deep = stem ? (float) Math.sqrt(random.nextFloat()) : skin + (1.0F - skin) * (float) Math.sqrt(random.nextFloat());
            this.big = 0.75F + random.nextFloat() * 0.5F;
            this.place = place;
            this.drop = stem ? this.ground() : 0.0;
            this.follow();
            this.look();
            if (cloud.burst && !stem && cloud.age <= 1) {
                double originY = cloud.foot + cloud.height(0.0F);
                this.xo = Mth.lerp(0.35, cloud.x, this.x);
                this.yo = Mth.lerp(0.35, originY, this.y);
                this.zo = Mth.lerp(0.35, cloud.z, this.z);
            } else {
                this.xo = this.x;
                this.yo = this.y;
                this.zo = this.z;
            }
        }

        private boolean fills() {
            return MushroomCloud.fills(this.age, this.lifetime, this.cloud.age - this.seen);
        }

        @Override
        protected void drift() {
            this.seen = this.cloud.age;
            if (this.stem && this.risen >= 1.0F && this.cloud.quiet < CAP_FED) {
                // It is inside the cap, and more comes after it: it wears twice as fast, or a long chain piles them up there.
                this.age++;
            }
            this.follow();
        }

        /** How far below the foot the ground is where this billow of the stem starts. */
        private double ground() {
            double out = this.cloud.size * waist(0.0F) * this.cloud.stemWidth() * this.deep;
            return this.cloud.below(this.cloud.x + Mth.cos(this.around) * out, this.cloud.z + Mth.sin(this.around) * out);
        }

        private void follow() {
            MushroomCloud c = this.cloud;
            float out;
            float up;
            if (this.stem) {
                this.place = drawnUp(this.place, c.quiet, this.pace);
                this.risen = this.place * shotUp(this.age);
                out = c.size * waist(this.risen) * c.stemWidth() * this.deep;
                up = c.height(c.age) * this.risen - (float) this.drop * sunk(this.risen);
                // By where it moves from, as it is drawn on its way from there.
                this.alight = this.inside;
                this.inside |= up >= inside(c.height(c.age), c.tube(c.age), c.nearGround);
                this.smoke(stemColor(c.stemDust, c.smoke, this.risen));
            } else {
                float turn = this.start - c.rolled;
                float tube = c.tube(c.age) * this.deep;
                // Allowing signed radius lets the torus start as a true 3D fireball sphere while ring < tube
                // instead of piling inner billows onto the center axis, then open seamlessly into a ring.
                out = c.ring(c.age) + tube * Mth.cos(turn);
                up = c.height(c.age) + tube * flattened(c.nearGround) * Mth.sin(turn);
                this.capShade = 1.0F + 0.13F * Mth.sin(turn);
            }
            double dx = Mth.cos(this.around) * out;
            double dz = Mth.sin(this.around) * out;
            // On top of its place in the cloud, so that it all rolls as one but no two parts of it move alike. The foot of the stem stands still.
            double unit = c.size * CAP_RADIUS;
            Vec3 push = Roll.churned(dx / unit, (up - c.height(c.age)) / unit, dz / unit, c.age * CHURN_PACE, c.eddies)
                .scale(churn(c.age, c.tube(c.age)) * (this.stem ? this.risen : 1.0F));
            this.setPos(c.x + dx + push.x, c.foot + up + push.y, c.z + dz + push.z);
        }

        /** On its way up from the crater it is dust like the rest, and catches fire only in the fireball: under it, that would flash. */
        @Override
        protected boolean alight() {
            return !this.stem || this.alight;
        }

        @Override
        protected float shadeScale() {
            return this.capShade == 0.0F ? 1.0F : this.capShade;
        }

        @Override
        public float getQuadSize(float partialTick) {
            boolean burstCap = this.cloud.burst && !this.stem;
            float grown = Math.min((this.age + partialTick) / (this.spare ? 30.0F : burstCap ? 4.0F : 8.0F), 1.0F);
            float swell = this.spare ? grown : burstCap ? 0.50F + 0.50F * grown : 0.35F + 0.65F * grown;
            float open = opened(this.cloud.age);
            float spread = this.stem ? 0.095F * this.cloud.stemWidth() * stemBillow(this.risen) : burstCap ? 0.135F + 0.045F * open : 0.11F + 0.07F * open;
            return this.big * swell * billowScale(this.cloud.size) * spread * this.endTaper(partialTick);
        }

        @Override
        public Optional<ParticleLimit> getParticleLimit() {
            return this.stem ? STEM_LIMIT : CAP_LIMIT;
        }
    }
}
