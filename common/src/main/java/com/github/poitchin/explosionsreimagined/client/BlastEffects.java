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
 * fragments trailing smoke, a ring of dust rolling out along the ground, and a column of smoke rising after it. The higher
 * above the ground it is, the less there is of what the ground has a part in, until it is only a ball of fire and smoke.
 */
final class BlastEffects {
    /** Blasts this recent (in ticks) and this near (in blocks) share the particles between them. */
    private static final int CROWD_TICKS = 16;
    /** Turning by this much each time spreads things evenly around, however many there are. */
    private static final double GOLDEN_ANGLE = Math.PI * (3.0 - Math.sqrt(5.0));
    private static final double CROWD_RANGE = 24.0;
    /** At least this long between flashes of the whole sky, in ticks, so chained TNT doesn't strobe. */
    private static final int SKY_FLASH_GAP = 30;
    /** How much longer the liveliest fireball burns, see {@link #lively}, and how much longer still in its hot spots. */
    private static final float LONGER_FIRE = 0.6F;
    private static final float HOT_SPOT = 0.8F;
    private static final int HOT_SPOTS = 7;
    /** How many puffs the ring of dust round one TNT's fireball has. */
    private static final float RING_DUST = 130.0F;
    /** How long a stem waits for the crater to open under it, in ticks. */
    static final int STEM_DELAY = 3;
    /** How long dust then joins it, in ticks: while the fireball climbs away, and ever less of it. */
    static final int STEM_FED = 60;
    /** How many billows it starts with, all along it, and how many then join it at the foot. */
    private static final float WHOLE_STEM = 60.0F;
    private static final float STEM_JOINS = 84.0F;
    /** How long the first of them to go lasts, in ticks, next to the smoke of one TNT. */
    private static final int STEM_LASTS = 58;

    /** The biggest crater, by the power of its blast, that still smokes more and for longer than a smaller one. */
    private static final float MAX_SMOULDER = 20.0F;
    /** How much each spot a crater smokes from gives off, next to the one before it. */
    private static final float VENT_FALLOFF = 0.5F;
    /** How much a crater gives off at first when a stem draws, next to its most once that no longer does. */
    private static final float DRAWN_SMOKE = 0.6F;

    /** A crater still smoking. */
    static final class Smoulder {
        final Vec3 center;
        /** How high the ground was that its crater is in. The blast itself may have been well above that. */
        final double ground;
        final float radius;
        final float amount;
        final int color;
        final BlastProfile profile;
        final int ticks;
        /** How long a stem over it draws, in ticks. Until then it only smokes a little, in towards the foot of that. */
        final int drawn;
        /** Water surface height if the blast was in or over water, so smoulder smoke never spawns underwater; NaN on land. */
        final double waterSurface;
        final List<Vent> vents;
        /** Its age when it begins. */
        int from;
        int age;

        /**
         * @param floor the height of the ground, see {@link Ground#floor}, or NaN if the crater is right by the blast
         * @param dust  the colour of the ground's dust, see {@link #smoulderColor}
         */
        Smoulder(Vec3 center, double floor, float power, float amount, int dust, BlastProfile profile, int drawn, double waterSurface, RandomSource random) {
            this.center = center;
            this.ground = Double.isFinite(floor) ? Math.min(floor, center.y) : center.y;
            this.radius = Math.min(power, MAX_SMOULDER);
            this.amount = amount;
            this.color = smoulderColor(profile, dust);
            this.profile = profile;
            this.ticks = 30 + (int) (this.radius * 7.0F);
            this.drawn = drawn;
            this.waterSurface = waterSurface;
            this.vents = amount > 0.0F ? vents(this.radius, this.ticks, random) : List.of();
        }
    }

    /**
     * One of the spots a crater smokes from.
     *
     * @param x      how far from the middle it is, next to the power, and z the same
     * @param share  how much of all the smoke comes from it
     * @param start  when it begins, in ticks, and how many ticks it goes on for
     * @param period how many ticks lie between its bursts, and phase where in one it begins, 0..1
     * @param vigor  how big its puffs are and how fast they rise, about 1
     * @param leanX  which way they drift off, in blocks a tick, and leanZ the same
     */
    record Vent(double x, double z, float share, int start, int length, float period, float phase, float vigor, double leanX, double leanZ) {
        /**
         * Its part of what the crater gives off in this tick. All of them together, over all the ticks once no stem draws
         * any longer, come to what one steady one would. Before that each gives off a little, so that none starts out of nowhere.
         */
        float rate(int age, int drawn, int ticks) {
            int own = age - drawn - this.start;
            double burst = Math.sin(Math.PI * (own / this.period + this.phase));
            // 8 ticks of nothing and 8 of coming up leave about (ticks - 14) / 2 of it.
            float free = (float) (ticks - 14) / (this.length - 14) * smoulderRate(own, this.length);
            float held = drawn > 0 && age >= 8 && own < 16 ? Mth.lerp(pull(age, drawn), 1.0F, DRAWN_SMOKE) * Math.min((age - 7) / 8.0F, 1.0F) : 0.0F;
            return this.share * Math.max(free, held) * (float) (2.0 * burst * burst);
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

    /** A stem that waits for the crater to open, so that it can stand in it. The fireball hides that it is late. */
    private record Stem(Boom boom, float fireRadius, float puff, float amount, float bloom, float burn, float last, int smoke, int dust, Updraft updraft, int due) {
    }

    private static final List<Smoulder> SMOULDERING = new ArrayList<>();
    private static final List<Fizz> FIZZING = new ArrayList<>();
    private static final List<Stem> STEMS = new ArrayList<>();
    private static int clock;
    private static int lastSkyFlash = -SKY_FLASH_GAP;

    private BlastEffects() {
    }

    static void clear() {
        SMOULDERING.clear();
        FIZZING.clear();
        STEMS.clear();
        Surface.clear();
        Ripple.clear();
        Swell.clear();
        Flash.clear();
        Shockwave.clear();
        GroundDust.clear();
        Scorch.clear();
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
        Chain chain = boom.chain();
        boolean surged = chain.surged();
        boolean hasCloud = chain.hasCloud();
        // The cloud shows the smoke of it all; that of each blast on its own only clutters the sky.
        float linger = profile.smoke().linger() * (hasCloud ? 0.28F : chain.dwarfs(radius) ? 0.45F : 1.0F);
        flash(minecraft, level, boom, distance, shareOfCrowd, surged);
        Openness openness = boom.openness();
        float confined = openness == null ? 0.0F : openness.confined();
        Water water = boom.water();
        // Under water the fire, smoke and dust give way to churned water, bubbles and silt.
        float dry = Water.dry(water);

        // Fewer, as they can't be told apart, from far away.
        float far = distance > 96.0 ? 0.55F : 1.0F;
        float amount = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft) * shareOfCrowd * far;
        Ground ground = boom.ground();
        float nearGround = boom.nearGround();
        int dust = ground == null ? 0x9A9A9A : mix(0x9A9A9A, ground.color(), nearGround);
        int smoke = mix(profile.smoke().color(), dust, profile.smoke().ground());
        if (!surged && BoomConfig.get().shockwave && profile.shockwave().strength() > 0.0F && shareOfCrowd > 0.4F && distance < radius * 30.0F) {
            Shockwave.add(level, boom, (1.0F - 0.6F * confined) * Mth.lerp(chain.nearBigIn(radius), 1.0F, Shockwave.SURGE));
        }
        if (!surged && amount > 0.0F && profile.dust() > 0.0F && shareOfCrowd > 0.4F && distance < radius * 30.0F) {
            GroundDust.add(boom, amount * profile.dust() * dry);
        }
        Scorch.add(minecraft, center, radius, profile, water, smoulderColor(profile, dust), chain.surgedScorch());
        // Where a blast big enough for a mushroom cloud can't raise one, as under the roof of a cave, it does what it can: it
        // burns and smokes for longer, the middle of its fireball climbs away and the top spreads, with a stem under it. Its
        // puffs, unlike the cloud's billows, go round what is in their way.
        float bloom = hasCloud || water != null || !BoomConfig.get().mushroomClouds || chain.dwarfs(radius) ? 0.0F : bloom(radius, confined);
        float lively = hasCloud || water != null ? 0.0F : lively(radius) * (1.0F - bloom);
        float burn = profile.fire().burn() * (1.0F + Math.max(1.2F * bloom, LONGER_FIRE * lively));
        // Under a cloud, the smoke of each blast on its own goes soon, however big it is.
        float last = linger * (hasCloud ? 1.0F : lasting(radius, bloom));
        int stemDust = mix(profile.smoke().color(), dust, MushroomCloud.stemGround(profile));
        float visualRadius = Math.min(radius, Boom.MAX_RADIUS);
        // Always record in SMOULDERING so shareOfCrowd() throttles crowded underwater chains too, but no smoke comes from
        // open water or from under ice. Under a mushroom cloud, that gives off the smoke of the whole crater at its end.
        float against = openness == null ? 0.0F : openness.against();
        float smoulderAmount = hasCloud ? 0.0F
            : water != null ? (water.capped() || water.under() >= 0.4F || ground == null ? 0.0F : amount * dry)
            : amount * Math.max(nearGround, against);
        // While a stem draws, it takes along what comes out of the crater. That is the last wisps after that.
        int drawn = Math.round(STEM_FED * Mth.sqrt(bloom) * nearGround);
        // Up against a wall, the crater is in that.
        SMOULDERING.add(new Smoulder(center, against > nearGround ? Double.NaN : boom.floor(), radius, smoulderAmount * (1.0F + 0.4F * bloom), dust, profile, drawn,
            water == null ? Double.NaN : water.surface(), random));
        if (!chain.surgedWet()) {
            Surface.schedule(minecraft, boom, amount);
        }
        if (water != null) {
            FIZZING.add(new Fizz(center, visualRadius, water, amount * water.under() * profile.water().bubbles(), 40 + (int) (visualRadius * 8.0F)));
        }
        if (amount <= 0.0F) {
            return;
        }
        // Particles grow with the blast, so their number needs to grow only a little.
        // For an instant open-air blast that raises a mushroom cloud, the cloud's cap IS the initial fireball — skip
        // spawning a second overlapping fireball here so one continuous mass expands, lifts off, and curls into the cap.
        boolean cloudFireball = chain.ownsFireball(radius);
        boolean compactFire = !cloudFireball && hasCloud && radius > 8.0F;
        float fireRadius = compactFire ? Math.min(visualRadius, 8.0F)
            : water != null && water.under() > 0.2F ? Math.min(visualRadius, 6.8F) : fireballRadius(visualRadius);
        float scale = fireRadius / 4.0F;
        float puff = puffScale(scale);
        float number = amount * Mth.sqrt(Math.max(scale, 0.25F));
        // Over ground or water, a blast goes out and up; high in the air, every way.
        double lowest = water != null ? 0.0 : nearGround - 1.0;
        if (water != null) {
            underWater(engine, level, boom, water, number, puff, random);
        }

        if (!cloudFireball) {
            // Under a mushroom cloud, only the cloud rolls.
            float rolling = hasCloud ? 0.0F : Roll.strength(radius, bloom, (1.0F - confined) * dry, nearGround);
            Roll roll = rolling > 0.0F ? new Roll(center, rolling, bloom, lively, fireRadius, random) : null;
            Vec3[] spots = hotSpots(random, lowest);
            float fireDensity = compactFire ? 60.0F : 54.0F;
            for (int i = count(random, fireDensity * number * profile.fire().amount() * dry); i > 0; i--) {
                // In a tunnel most of it rushes along.
                boolean along = random.nextFloat() < confined * 0.75F;
                Vec3 way = along ? openness.wayOut(random) : direction(random, lowest);
                // Cube root: evenly through the ball rather than bunched in the middle.
                double frac = Math.cbrt(random.nextDouble());
                double reach = fireRadius * frac;
                double speed = reach * (compactFire ? 0.22 : 0.30) * (along ? openness.push() : 1.0);
                float size = puff * (1.1F + random.nextFloat() * 0.7F);
                // Outer puffs cool first so dark smoke wraps around the fireball rather than punching holes across the hot core.
                int fire = Math.max((int) ((7.5 + 3.5 * (1.0 - frac) + random.nextFloat() * 3.0) * burn * (1.0F + HOT_SPOT * lively * hot(way, spots))), 1);
                double x = center.x + way.x * 0.3 * puff;
                double y = center.y + way.y * 0.3 * puff;
                double z = center.z + way.z * 0.3 * puff;
                // In a puddle or just below the waterline, the dry share of the fireball vents out above the surface.
                if (water != null && !water.capped() && y < water.surface() + 0.15) {
                    y = water.surface() + 0.15 + random.nextDouble() * 0.25;
                }
                if (water != null && Solids.blocks(level, x, y, z, Solids.Medium.AIR)) {
                    continue;
                }
                double horiz = Math.hypot(way.x, way.z) * frac;
                double rise = fireballRise(scale, horiz, bloom, random.nextDouble(), along) * updraft(nearGround);
                double spread = 0.022 * bloom * Roll.spreading(rolling) * Math.clamp(way.y * 1.6, 0.0, 1.0);
                launch(engine, new PuffParticle(level, x, y, z, way.x * speed, way.y * speed, way.z * speed, flames, fire,
                    fire + (int) ((34 + random.nextInt(46)) * last),
                    size * 0.55F, size * 1.40F, 0.24F, along ? 0.82 : 0.72, 0.0, smoke).buoyant(rise).spreading(way.x * spread, way.z * spread)
                    .rolling(along ? null : roll));
            }
        }

        if (!cloudFireball && bloom > 0.0F && nearGround > 0.0F) {
            Updraft updraft = new Updraft(center.x, center.z, center.y + 0.3 * puff, fireRadius * MushroomCloud.stemWidth(radius, nearGround),
                0.10 * fireRadius, stemRise(scale, bloom) * updraft(nearGround), (int) (STEM_LASTS * last));
            STEMS.add(new Stem(boom, fireRadius, puff, amount, bloom, burn, last, smoke, stemDust, updraft, clock + STEM_DELAY));
        }

        float emberScale = Math.min(radius, 32.0F) / 4.0F;
        float emberNumber = amount * Mth.sqrt(Math.max(emberScale, 0.25F));
        float emberTrail = emberScale <= 1.0F ? emberScale : Math.min(1.0F + (emberScale - 1.0F) * 0.14F, 1.65F);
        float emberSizeBoost = emberScale <= 1.0F ? 1.0F : Math.min(1.0F + (emberScale - 1.0F) * 0.08F, 1.35F);
        int extraTrail = radius > 8.0F ? Math.min((int) ((radius - 8.0F) * 0.45F), 10) : 0;
        int extraLife = radius > 8.0F ? Math.min((int) ((radius - 8.0F) * 0.8F), 18) : 0;
        int streamerStep = radius >= Chain.BIG ? 3 : 5;
        for (int i = count(random, 34.0F * emberNumber * profile.embers().amount() * dry); i > 0; i--) {
            Vec3 way = random.nextFloat() < confined * 0.8F ? openness.wayOut(random) : direction(random, lowest);
            double speed = (0.45 + random.nextDouble() * 0.75) * Mth.sqrt(emberScale) * profile.embers().speed();
            boolean streamer = i % streamerStep == 0;
            double ey = water != null && !water.capped() ? Math.max(center.y + 0.2, water.surface() + 0.2) : center.y + 0.2;
            launch(engine, new EmberParticle(level, center.x, ey, center.z, way.x * speed, way.y * speed * 0.8 + 0.22 * nearGround, way.z * speed,
                profile.embers().sprite(), flames, 18 + extraLife + random.nextInt(26),
                (streamer ? 0.16F : 0.08F + random.nextFloat() * 0.06F) * emberSizeBoost, streamer ? 13 + extraTrail : 0, emberTrail, smoke));
        }

        if (ground != null && water != null && ground.y() < water.surface()) {
            silt(engine, level, boom, ground, water, number, puff, random);
        } else if (ground != null && !chain.surgedOpen()) {
            int light = mix(dust, 0xFFFFFF, 0.25F);
            int ring = count(random, RING_DUST * number * profile.dust() * nearGround);
            RingDust.Ring shape = new RingDust.Ring(center, ground.y(), radius * 1.15, fireRadius * 0.65, fireRadius * 0.75, 4.5, fireRadius * 0.3, fireRadius * 0.17, 0.12F, random.nextDouble() * Math.TAU, light);
            for (int i = 0; i < ring; i++) {
                if (random.nextFloat() >= confined * 0.85F) {
                    launch(engine, RingDust.of(level, shape, i, ring, 26 + random.nextInt(24), puff * (0.5F + random.nextFloat() * 0.35F), random));
                    continue;
                }
                // In a tunnel it can't spread as a ring, and there is no need for as much.
                if (random.nextFloat() >= 0.4F) {
                    continue;
                }
                Vec3 way = openness.wayOut(random);
                double angle = Math.atan2(way.z, way.x);
                double speed = fireRadius * (0.13 + random.nextDouble() * 0.09) * openness.push();
                double out = fireRadius * 0.35;
                float size = puff * (0.5F + random.nextFloat() * 0.35F);
                launch(engine, new PuffParticle(level, center.x + Math.cos(angle) * out, ground.y() + 0.25 + random.nextDouble() * 0.3,
                    center.z + Math.sin(angle) * out, Math.cos(angle) * speed, 0.02 + random.nextDouble() * 0.04, Math.sin(angle) * speed,
                    24 + random.nextInt(26), size * 0.5F, size * 1.5F, 0.16F, 0.87, 0.001, light));
            }
        }
    }

    /**
     * Shows a particle in this very tick, already under way. The game would take it in only on its next one, and then have it
     * hang still for that long, while the crater is open at once.
     */
    static void launch(ParticleEngine engine, Particle particle) {
        particle.tick();
        if (particle.isAlive()) {
            ((ParticleEngineNow) engine).explosions_reimagined$addNow(particle);
        }
    }

    /**
     * What ties a fireball that climbs away to its crater, a tick's worth of it. As that of a {@link MushroomCloud}, it is
     * there from the crater's floor up as soon as the crater is open, and its {@link Updraft} keeps drawing dust up through
     * it from there. As less and less of that comes, the stem thins out from below.
     */
    private static void stem(ParticleEngine engine, ClientLevel level, Stem stem, RandomSource random) {
        Vec3 center = stem.boom.center();
        BlastProfile profile = stem.boom.profile();
        float nearGround = stem.boom.nearGround();
        int late = clock - stem.due;
        double lowest = MushroomCloud.lowest(center.y, stem.boom.floor(), stem.boom.radius());
        // Down in a crater, or from a blast above the ground, it is longer, and takes more to fill.
        double pit = Math.max(center.y - Solids.floor(level, center.x, center.y, center.z, lowest), 0.0);
        if (late == 0) {
            stem.updraft.from(center.y - pit);
        }
        float number = (1.0F + (float) pit / 10.0F) * stem.amount * profile.fire().amount() * Mth.sqrt(stem.bloom) * nearGround;
        int whole = late == 0 ? count(random, WHOLE_STEM * number) : 0;
        for (int i = 0; i < whole; i++) {
            billow(engine, level, stem, lowest, stemStart((i + random.nextFloat()) / whole), late, random);
        }
        for (int i = count(random, stemJoins(late) * number); i > 0; i--) {
            billow(engine, level, stem, lowest, 0.0F, late, random);
        }
    }

    /**
     * @param high how high in the stem it starts: 0 on the crater's floor, 1 in the fireball
     * @param late how long after the stem began, in ticks
     */
    private static void billow(ParticleEngine engine, ClientLevel level, Stem stem, double lowest, float high, int late, RandomSource random) {
        Vec3 center = stem.boom.center();
        BlastProfile profile = stem.boom.profile();
        float nearGround = stem.boom.nearGround();
        float width = MushroomCloud.stemWidth(stem.boom.radius(), nearGround);
        double angle = random.nextDouble() * Math.PI * 2.0;
        double out = Math.sqrt(random.nextDouble()) * stem.fireRadius * stemReach(high) * width;
        float size = stem.puff * width * (0.75F + random.nextFloat() * 0.35F);
        // What comes up from the ground is dust, and only the top is hot enough to burn.
        int fire = (int) ((6 + random.nextInt(6)) * MushroomCloud.stemHeat(high) * stem.burn * nearGround);
        double x = center.x + Math.cos(angle) * out;
        double z = center.z + Math.sin(angle) * out;
        double floor = Math.min(Solids.floor(level, x, center.y, z, lowest), center.y);
        engine.add(new StemPuff(level, x, Mth.lerp(high, floor, stem.updraft.top()), z, stem.updraft, late, Sprites.flames(profile.fire()), fire,
            // It goes when the others do.
            fire + Math.max((int) ((STEM_LASTS + random.nextInt(22)) * stem.last) - late, 10), size, stem.dust, stem.smoke));
    }

    /**
     * A blast under water: its gas swells as a ball of churned white water, is pressed back in and swells again, and a burst
     * of bubbles races out of it. Another goes up as it closes, and they keep coming for a while after (see {@link Fizz}).
     */
    private static void underWater(ParticleEngine engine, ClientLevel level, Boom boom, Water water, float number, float scale, RandomSource random) {
        Vec3 center = boom.center();
        float radius = Math.min(boom.radius(), 12.0F);
        float wet = water.under();
        int churn = mix(water.color(), boom.profile().water().foam(), 0.8F);
        float pulse = pulse(water.depth(), boom.radius());
        double subY = Math.min(center.y, water.surface() - 0.2);
        Vec3 middle = new Vec3(center.x, subY, center.z);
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
            launch(engine, new ChurnParticle(level, x, y, z, way.x * speed, way.y * speed, way.z * speed, 22 + random.nextInt(24), size * 0.45F, size * 1.2F,
                0.35F, 0.72, 0.02, churn, middle, pulse));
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

    /** How strongly a blast's gas falls back in on itself, 0..1: only deep down, as from a shallow one it vents straight through the surface. */
    static float pulse(float depth, float radius) {
        return Math.clamp((depth / Math.clamp(radius, 0.1F, 12.0F) - 0.5F) / 0.5F, 0.0F, 1.0F);
    }

    /** Silt stirred up from the bed of the water, rolling out slowly and hanging in it. */
    private static void silt(ParticleEngine engine, ClientLevel level, Boom boom, Ground ground, Water water, float number, float scale, RandomSource random) {
        Vec3 center = boom.center();
        float radius = Math.min(boom.radius(), 12.0F);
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

    /** Effective blast radius for a surge's shockwave, ground dust, and surface plume (monotonic across {@link Chain#BIG}). */
    static float surgeRadius(float size, boolean single) {
        float visual = Math.min(size, Chain.MAX_SIZE);
        return single ? Math.min(visual, 40.0F) : visual * 0.8F;
    }

    /** What a chain of explosions adds each time it has grown a good deal: a flash, a wave and a wall of dust of its own size. */
    static void surge(Minecraft minecraft, ClientLevel level, Vec3 center, float size, boolean silent, BlastProfile profile, boolean open,
        @Nullable Water water, @Nullable Ground knownGround, double floor, boolean hasColumn, boolean single) {
        float visual = Math.min(size, Chain.MAX_SIZE);
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(center);
        if (BoomConfig.get().flash && !minecraft.options.hideLightningFlash().get() && profile.flash().size() > 0.0F && inSight(minecraft, level, center)) {
            // Under water, a dim glow in it.
            int color = water == null ? profile.flash().color() : mix(0, mix(profile.flash().color(), 0x9FE8FF, 0.7F), 0.45F);
            int flashTicks = Math.clamp(Math.round(5.0F + visual * 0.16F), 7, 11);
            float flashSize = visual * (single ? 4.8F : 4.0F) * profile.flash().size() * (water == null ? 1.0F : 0.7F);
            Flash.add(center.add(0.0, visual * 0.2, 0.0), flashSize, color, flashTicks);
        }
        Ground ground = knownGround != null ? knownGround : Ground.under(level, center, visual, water != null);
        float amount = Math.min(BoomConfig.get().smoke * BoomConfig.particleShare(minecraft), 1.5F);
        Boom whole = new Boom(center, surgeRadius(size, single), silent, profile, ground, floor, null, water);
        if (BoomConfig.get().shockwave && profile.shockwave().strength() > 0.0F && distance < visual * 30.0F) {
            Shockwave.surge(level, whole);
            if (water != null && !water.capped() && water.depth() < visual * 1.5F) {
                Shockwave.condensation(level, whole);
            }
        }
        if (water != null) {
            // A dome and slick break the surface; a WaterColumn takes over the main plume when active.
            Surface.schedule(minecraft, whole, amount, hasColumn);
            return;
        }
        if (!single) {
            // A single blast marks the ground itself.
            Scorch.add(minecraft, center, visual, profile, null,
                smoulderColor(profile, ground == null ? 0x9A9A9A : mix(0x9A9A9A, ground.color(), whole.nearGround())), true);
        }
        if (amount > 0.0F && profile.dust() > 0.0F && distance < visual * 30.0F) {
            GroundDust.surge(whole, amount * profile.dust());
        }
        if (ground == null || !open) {
            return;
        }
        RandomSource random = level.getRandom();
        int light = mix(ground.color(), 0xFFFFFF, 0.2F);
        float skirt = 160.0F + Math.max(visual - 12.0F, 0.0F) * 4.0F;
        int ring = count(random, skirt * amount * profile.dust() * whole.nearGround());
        RingDust.Ring shape = new RingDust.Ring(center, ground.y(), visual * 0.9, visual * 0.45, visual * 0.8, 14.0, visual * 0.2, visual * 0.1, 0.06F, random.nextDouble() * Math.TAU, light);
        for (int i = 0; i < ring; i++) {
            launch(minecraft.particleEngine, RingDust.of(level, shape, i, ring, 45 + random.nextInt(45), Math.min(visual * (0.07F + random.nextFloat() * 0.05F), 3.0F), random));
        }
    }

    private static void flash(Minecraft minecraft, ClientLevel level, Boom boom, double distance, float shareOfCrowd, boolean surged) {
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
        if (!surged && look.size() > 0.0F && shareOfCrowd > 0.5F && inSight(minecraft, level, center)) {
            Flash.add(center.add(0.0, 0.3, 0.0), Math.min(boom.radius(), Boom.MAX_RADIUS) * 5.0F * size,
                mix(0, mix(look.color(), 0x9FE8FF, wet * 0.7F), bright));
        }
        // Near and in the open, the surroundings light up too, as they do for lightning.
        if (lightsSky(look, boom.radius(), wet, distance) && clock - lastSkyFlash >= SKY_FLASH_GAP && level.canSeeSky(BlockPos.containing(center).above())) {
            lastSkyFlash = clock;
            level.setSkyFlashTime(surged && boom.radius() >= Chain.BIG ? 4 : 2);
        }
    }

    /** Whether a blast is bright, dry and near enough to light up the sky. */
    static boolean lightsSky(BlastProfile.Flash look, float radius, float wet, double distance) {
        return look.size() > 0.0F && wet < 0.5F && distance < radius * 16.0F;
    }

    /** Whether the camera can see a blast, or at least the air just over it. */
    private static boolean inSight(Minecraft minecraft, ClientLevel level, Vec3 center) {
        Vec3 eye = minecraft.gameRenderer.mainCamera().position();
        return level.clip(new ClipContext(eye, center.add(0.0, 1.5, 0.0), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, minecraft.player)).getType()
            == HitResult.Type.MISS;
    }

    /**
     * Advances existing flashes, shockwaves, ripples and ground-dust waves before new blasts of this tick are started, so
     * newly created effects render their full first tick from age 0 and ground dust stays right behind the shockwave front.
     */
    static void tickWaves(Minecraft minecraft, ClientLevel level) {
        Flash.tick();
        Shockwave.tick();
        GroundDust.tick(minecraft, level);
        Ripple.tick();
        Swell.tick();
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        clock++;
        Scorch.tick(minecraft, level);
        RandomSource random = level.getRandom();
        fizz(minecraft, level, random);
        STEMS.removeIf(stem -> {
            if (clock < stem.due) {
                return false;
            }
            stem(minecraft.particleEngine, level, stem, random);
            return clock - stem.due >= STEM_FED - 1;
        });
        Surface.tick(minecraft, level);
        for (Iterator<Smoulder> it = SMOULDERING.iterator(); it.hasNext(); ) {
            Smoulder crater = it.next();
            int age = crater.age++ - crater.from;
            if (age >= crater.drawn + crater.ticks) {
                it.remove();
                continue;
            }
            if (crater.amount <= 0.0F) {
                continue;
            }
            // Wait for the main fireball to begin lifting off, then let thin wisps up behind it from a few spots in the crater.
            if (age < 8) {
                continue;
            }
            float scale = puffScale(crater.radius / 4.0F);
            boolean dry = Double.isNaN(crater.waterSurface);
            // It comes from the crater's floor, and takes more to show above the edge the deeper that is.
            double pit = dry ? Math.max(crater.ground - floor(level, crater, crater.center.x, crater.center.z), 0.0) : 0.0;
            float more = 1.0F + (float) pit / (4.0F * scale);
            float wanted = 1.1F * crater.amount * crater.profile.smoke().column() * more;
            // Low and thin along the ground at first, in to the stem, it straightens up and grows as that dies out.
            float pull = pull(age, crater.drawn);
            float free = 1.0F - pull;
            for (Vent vent : crater.vents) {
                for (int i = count(random, wanted * vent.rate(age, crater.drawn, crater.ticks)); i > 0; i--) {
                    double x = crater.center.x + vent.x * crater.radius + (random.nextDouble() - 0.5) * 0.5 * scale;
                    double z = crater.center.z + vent.z * crater.radius + (random.nextDouble() - 0.5) * 0.5 * scale;
                    double y = crater.center.y;
                    if (dry) {
                        y = floor(level, crater, x, z);
                        // Hard ground is dug out less far, and what is left whole around the crater doesn't smoke.
                        for (int tries = 0; tries < 3 && Math.max(crater.ground - y, 0.0) < 0.4 * pit; tries++) {
                            x = Mth.lerp(0.5, x, crater.center.x);
                            z = Mth.lerp(0.5, z, crater.center.z);
                            y = floor(level, crater, x, z);
                        }
                        // Not off the top of water that has run into it, nor from the bottom of that.
                        if (!Solids.blocks(level, x, y - 0.1, z, Solids.Medium.WATER) || !Solids.blocks(level, x, y + 0.1, z, Solids.Medium.WATER)) {
                            continue;
                        }
                        y += random.nextDouble() * 0.4 * scale;
                    } else {
                        y = Math.max(y, crater.waterSurface + 0.15);
                    }
                    float size = scale * (0.36F + random.nextFloat() * 0.26F) * vent.vigor * (0.75F + 0.25F * free);
                    // Out of a bigger crater it has further to go.
                    double up = Mth.sqrt(scale);
                    double rise = up * vent.vigor * (0.45F + 0.55F * free);
                    // With this drag, a puff drifts about 28 times as far as it goes in its first tick.
                    double in = 0.45 * pull / 28.0;
                    minecraft.particleEngine.add(new PuffParticle(level, x, y, z,
                        (random.nextDouble() - 0.5) * 0.025 + vent.leanX * up * free + (crater.center.x - x) * in, (0.09 + random.nextDouble() * 0.05) * rise,
                        (random.nextDouble() - 0.5) * 0.025 + vent.leanZ * up * free + (crater.center.z - z) * in,
                        (int) ((45 + random.nextInt(45)) * Math.sqrt(up) * (0.75F + 0.25F * free) * crater.profile.smoke().linger()), size * 0.55F, size * 1.45F,
                        0.035F, 0.965, 0.0036 * rise, crater.color));
                }
            }
        }
    }

    /** How high the floor of a crater is here, or the ground it is in where nothing is within reach, as over a cave or a drop. */
    private static double floor(ClientLevel level, Smoulder crater, double x, double z) {
        double lowest = crater.ground - MushroomCloud.craterDepth(crater.radius);
        double floor = Solids.floor(level, x, crater.center.y, z, lowest);
        return floor > lowest ? Math.min(floor, crater.center.y) : crater.ground;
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
            if (fizz.age == ChurnParticle.CLOSED) {
                // The gas has just closed in on itself, and what is left of it shoots up.
                float reach = Math.min(fizz.radius, 12.0F) * 0.25F;
                for (int i = count(random, 32.0F * fizz.amount * Mth.sqrt(Math.max(scale, 0.25F)) * pulse(water.depth(), fizz.radius)); i > 0; i--) {
                    Vec3 way = direction(random, -0.3).scale(reach * Math.cbrt(random.nextDouble()));
                    double by = Math.min(fizz.center.y + way.y, water.surface() - 0.2);
                    if (!Solids.blocks(level, fizz.center.x + way.x, by, fizz.center.z + way.z, Solids.Medium.WATER)) {
                        bubble(minecraft.particleEngine, fizz.center.x + way.x, by, fizz.center.z + way.z, way.x * 0.4, 0.6 + random.nextDouble() * 1.4,
                            way.z * 0.4, 1.2F + random.nextFloat() * 2.0F);
                    }
                }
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

    /**
     * How much longer the fireball of a blast burns, and how much its smoke goes on swelling and churning, 0..1: hardly for a
     * TNT, which is over quickly, and ever more on the way up to a mushroom cloud.
     */
    static float lively(float radius) {
        return Math.clamp((radius - 2.0F) / 9.0F, 0.0F, 1.0F);
    }

    /** Which ways a fireball burns longest, so that patches of it still glow between the smoke. */
    private static Vec3[] hotSpots(RandomSource random, double lowest) {
        Vec3[] spots = new Vec3[HOT_SPOTS];
        for (int i = 0; i < HOT_SPOTS; i++) {
            spots[i] = direction(random, Math.max(lowest, -0.2));
        }
        return spots;
    }

    /** How close to the middle of one of those it is this way, 0..1. */
    static float hot(Vec3 way, Vec3[] spots) {
        double nearest = -1.0;
        for (Vec3 spot : spots) {
            nearest = Math.max(nearest, way.dot(spot));
        }
        return (float) Math.clamp((nearest - 0.80) / 0.15, 0.0, 1.0);
    }

    /**
     * How much of a mushroom cloud there is to the fireball of a blast that raises none, 0..1. Below {@link Chain#BIG} there
     * is nothing of one, nor a stem: those are all the same kind of blast, only bigger and bigger.
     */
    static float bloom(float radius, float confined) {
        return radius < Chain.BIG ? 0.0F : 1.0F - confined;
    }

    /**
     * Buoyant upward drift for fireball smoke: hotter core rises faster than outer rim, and scales gently with blast size.
     *
     * @param horiz how far out from the middle, 0..1
     * @param bloom see {@link #bloom}: it lifts the core more still
     * @param luck  0..1, as no two billows rise alike
     */
    static double fireballRise(float scale, double horiz, float bloom, double luck, boolean along) {
        double sizeBoost = Mth.sqrt(Math.max(scale, 0.35F));
        double out = Math.clamp(horiz, 0.0, 1.0);
        double core = 1.0 - 0.55 * out;
        double base = (0.085 + luck * 0.045) * sizeBoost * (0.55 + 0.75 * core) * (1.0 + 0.7 * bloom * (1.0 - out));
        return along ? base * 0.65 : base;
    }

    /** How fast smoke rises next to that of a blast on the ground, which can go nowhere but up. */
    static double updraft(float nearGround) {
        return Mth.lerp(nearGround, 0.6, 1.0);
    }

    /** How fast the top of the stem rises. It keeps up with the fireball's rim, but not with its core. */
    static double stemRise(float scale, float bloom) {
        return 0.64 * fireballRise(scale, 0.0, bloom, 0.5, false);
    }

    /**
     * How long the smoke of a blast lasts, next to that of one TNT: a little longer the bigger it is, up to power 12, and
     * longer still with a {@link #bloom}.
     */
    static float lasting(float radius, float bloom) {
        return 1.0F + 0.7F * Math.clamp((radius - 4.0F) / 8.0F, 0.0F, 1.0F) + 0.6F * bloom;
    }

    /** How many billows join a stem at the foot in a tick: ever fewer, down to none. */
    static float stemJoins(int late) {
        return 2.0F * STEM_JOINS / STEM_FED * Math.max(1.0F - (float) late / STEM_FED, 0.0F);
    }

    /** How high in a stem each of the billows it starts with goes, 0..1 from its foot up: closer together where it is wider. */
    static float stemStart(float along) {
        return (float) Math.pow(along, 1.4);
    }

    /** How far out a stem reaches, as a share of the fireball: it flares towards the foot, to fill the bottom of its crater. */
    static double stemReach(float high) {
        return 0.12 + 0.26 * (1.0 - high) * (1.0 - high);
    }

    /**
     * Lets the crater under a mushroom cloud smoke.
     *
     * @param before what it gave off already, which this takes the place of when more has gone off since
     * @param floor  the height of the ground, see {@link Ground#floor}
     * @param power  that of all that went off
     * @param drawn  how long its stem still draws, in ticks
     */
    static Smoulder smoulder(@Nullable Smoulder before, Vec3 center, double floor, float power, float amount, int dust, BlastProfile profile, int drawn,
        RandomSource random) {
        SMOULDERING.remove(before);
        Smoulder crater = new Smoulder(center, floor, power, amount * 2.0F, dust, profile, drawn, Double.NaN, random);
        // It is no new blast, to make those near it smoke less.
        crater.from = CROWD_TICKS;
        crater.age = CROWD_TICKS;
        SMOULDERING.add(crater);
        return crater;
    }

    /**
     * The colour of what a crater of any size gives off: as much loose dust as smoke, for most of the soot left with the
     * fireball. So it is lighter than that, and darker than the stem.
     */
    static int smoulderColor(BlastProfile profile, int dust) {
        return mix(profile.smoke().color(), dust, Math.min(profile.smoke().ground() * 2.3F, 0.5F));
    }

    /** From how many spots a crater smokes, by the power of the blast. */
    static int smoulderSpots(float power) {
        return 3 + (int) (power / 8.0F);
    }

    /**
     * Those spots, the strongest first. No two are alike, or they would stand there like pillars: each gives off far less than
     * the one before, for a shorter while, and they lie about at random, though rarely all in one place.
     */
    static List<Vent> vents(float power, int ticks, RandomSource random) {
        int spots = smoulderSpots(power);
        float first = random.nextFloat() * Mth.TWO_PI;
        float all = (1.0F - (float) Math.pow(VENT_FALLOFF, spots)) / (1.0F - VENT_FALLOFF);
        List<Vent> vents = new ArrayList<>(spots);
        for (int spot = 0; spot < spots; spot++) {
            float strength = (float) Math.pow(VENT_FALLOFF, spot);
            double angle = first + spot * GOLDEN_ANGLE + (random.nextDouble() - 0.5) * 1.8;
            // The strongest is never in the middle, where it would pass for what is left of the stem.
            double out = 0.62 * Math.sqrt(spot == 0 ? 0.25 + random.nextDouble() * 0.75 : random.nextDouble());
            int length = Math.max((int) (ticks * (spot == 0 ? 0.75F + random.nextFloat() * 0.2F : 0.4F + random.nextFloat() * 0.35F)), 20);
            double lean = random.nextDouble() * Math.TAU;
            double leaning = 0.02 + random.nextDouble() * 0.04;
            vents.add(new Vent(Math.cos(angle) * out, Math.sin(angle) * out, strength / all, (int) (random.nextFloat() * (ticks - length)), length,
                14.0F + random.nextFloat() * 12.0F, random.nextFloat(), 0.7F + 0.45F * strength, Math.cos(lean) * leaning, Math.sin(lean) * leaning));
        }
        return vents;
    }

    /** How much of what comes out of a crater still goes in to the foot of its stem, from 1 down to 0 once that no longer draws. */
    static float pull(int age, int drawn) {
        return age >= drawn ? 0.0F : Math.min(1.0F - (float) age / drawn, 1.0F);
    }

    /** Delayed crater after-smoulder envelope: silent while the fireball fills the pit, then ramps in softly and fades out. */
    static float smoulderRate(int age, int ticks) {
        if (age < 8 || age >= ticks) {
            return 0.0F;
        }
        float ramp = Math.min((age - 7) / 8.0F, 1.0F);
        float fade = 1.0F - (float) (age - 8) / Math.max(ticks - 8, 1);
        return ramp * fade;
    }

    /** Softens non-cloud fireball spread above charged-creeper scale so power 8–11 stays dense and never overshadows power-12 mushroom clouds. */
    static float fireballRadius(float radius) {
        return radius <= 6.0F ? radius : 6.0F + Math.min(radius - 6.0F, 12.0F) * 0.45F;
    }

    /** Softens sprite size above charged-creeper scale so huge blasts stay crisp instead of giant blocky quads. */
    static float puffScale(float scale) {
        return scale <= 1.5F ? scale : Math.min(1.5F + Mth.sqrt(scale - 1.5F) * 0.75F, 2.65F);
    }

    /** A whole number that comes to {@code wanted} on average. */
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
