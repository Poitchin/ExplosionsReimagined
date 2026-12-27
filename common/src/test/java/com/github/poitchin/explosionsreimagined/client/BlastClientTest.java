package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class BlastClientTest {
    private static final Vec3 SPOT = new Vec3(10.5, 64.0625, -3.5);

    @Test
    void pairsPayloadAndVanillaInEitherOrder() {
        BlastClient.Matcher matcher = new BlastClient.Matcher();
        assertFalse(matcher.matchOrRemember(SPOT, true, 1));
        assertTrue(matcher.matchOrRemember(SPOT, false, 1));

        assertFalse(matcher.matchOrRemember(SPOT, false, 2));
        assertTrue(matcher.matchOrRemember(SPOT, true, 2));
    }

    @Test
    void repeatedBlastsAtSameSpotAreNotSwallowed() {
        BlastClient.Matcher matcher = new BlastClient.Matcher();
        // Rapid TNT blast chamber on a modded server: every pair starts a new blast.
        for (int tick = 0; tick < 100; tick += 10) {
            assertFalse(matcher.matchOrRemember(SPOT, true, tick), "payload at tick " + tick);
            assertTrue(matcher.matchOrRemember(SPOT, false, tick), "vanilla at tick " + tick);
        }
        // Vanilla-only server: repeated vanilla packets at the same spot still start each time.
        assertFalse(matcher.matchOrRemember(SPOT, false, 200));
        assertFalse(matcher.matchOrRemember(SPOT, false, 210));
    }

    @Test
    void unmatchedEntriesExpire() {
        BlastClient.Matcher matcher = new BlastClient.Matcher();
        assertFalse(matcher.matchOrRemember(SPOT, true, 0));
        matcher.expire(BlastClient.REMEMBERED + 1);
        assertFalse(matcher.matchOrRemember(SPOT, false, BlastClient.REMEMBERED + 1));
    }

    @Test
    void theQuietestMakesWay() {
        // A chain still going off keeps its cloud; of those as quiet as each other, the oldest goes.
        assertEquals(17, Chain.quietest(List.of(2, 17, 5), quiet -> quiet));
        assertEquals("a", Chain.quietest(List.of("a", "b", "c"), quiet -> 0));
    }

    @Test
    void aBillowTheGameDroppedLeavesItsPlaceInTheCap() {
        assertTrue(MushroomCloud.fills(0, 300, 1));
        assertTrue(MushroomCloud.fills(195, 300, 0));
        assertFalse(MushroomCloud.fills(196, 300, 0));
        assertFalse(MushroomCloud.fills(0, 300, 4));
    }

    @Test
    void aBlastWithoutAFlashLeavesTheSkyDark() {
        BlastProfile.Flash none = new BlastProfile.Flash(0.0F, 0xFFFFFF);
        assertTrue(BlastEffects.lightsSky(BlastProfile.Flash.USUAL, 4.0F, 0.0F, 20.0));
        assertFalse(BlastEffects.lightsSky(none, 4.0F, 0.0F, 20.0));
        assertFalse(BlastEffects.lightsSky(BlastProfile.Flash.USUAL, 4.0F, 1.0F, 20.0));
        assertFalse(BlastEffects.lightsSky(BlastProfile.Flash.USUAL, 4.0F, 0.0F, 70.0));
    }

    @Test
    void debrisCountScalesAcrossFullSliderRange() {
        RandomSource random = RandomSource.create(1L);
        assertEquals(0, Debris.piecesForBlock(random, 0.0F));
        assertEquals(1, Debris.piecesForBlock(random, 0.5F));
        assertEquals(2, Debris.piecesForBlock(random, 1.0F));
        assertEquals(3, Debris.piecesForBlock(random, 1.5F));
        assertEquals(4, Debris.piecesForBlock(random, 2.0F));
    }

    @Test
    void puffScaleMatchesVanillaUpToChargedCreeperAndCapsLargeBlasts() {
        assertEquals(1.0F, BlastEffects.puffScale(1.0F), 1.0E-5F);
        assertEquals(1.5F, BlastEffects.puffScale(1.5F), 1.0E-5F);
        assertTrue(BlastEffects.puffScale(4.0F) > 1.5F);
        assertTrue(BlastEffects.puffScale(4.0F) <= 2.65F);
        assertEquals(2.65F, BlastEffects.puffScale(16.0F), 1.0E-5F);
    }

    @Test
    void singleBigBlastFillsFullMushroomCapWithinFeedWindow() {
        int feedTicks = MushroomCloud.CAP_FED - 1;
        for (float size : new float[] {12.0F, 16.0F, 24.0F, 48.0F, 100.0F}) {
            int target = MushroomCloud.capTarget(size, 1.0F);
            int rate = MushroomCloud.capSpawnRate(target);
            assertTrue(rate * feedTicks >= target, "size " + size + " reaches target " + target);
        }
        assertEquals(MushroomCloud.capTarget(48.0F, 1.0F), MushroomCloud.capTarget(100.0F, 1.0F));
    }

    @Test
    void highPowerBlastsOnLaterTicksStartTheirOwnChain() {
        // Regular TNT chains across ticks within reach.
        assertTrue(Chain.joins(SPOT, 12.0F, 10, false, SPOT.add(30.0, 0.0, 0.0), 4.0F, false));
        // Consecutive power-32 blasts on later ticks stay independent so each gets its own surge, cloud, and sound.
        assertFalse(Chain.joins(SPOT, 32.0F, 1, false, SPOT, 32.0F, false));
        assertFalse(Chain.joins(SPOT, 32.0F, 15, false, SPOT.add(20.0, 0.0, 0.0), 32.0F, false));
        // Same-tick overlapping high-power blasts merge (matching Boom.merge), while separated ones stay independent.
        assertTrue(Chain.joins(SPOT, 32.0F, 0, false, SPOT.add(10.0, 0.0, 0.0), 32.0F, false));
        assertFalse(Chain.joins(SPOT, 32.0F, 0, false, SPOT.add(50.0, 0.0, 0.0), 32.0F, false));
        // Dry and submerged blasts never share a chain.
        assertFalse(Chain.joins(SPOT, 16.0F, 0, true, SPOT, 4.0F, false));
        assertFalse(Chain.joins(SPOT, 16.0F, 0, false, SPOT, 4.0F, true));
    }

    /** Sets off TNT in one spot, this many ticks apart, and returns the size of the chain after the last. */
    private static float chainOf(int blasts, int gap) {
        Chain.clear();
        Boom tnt = new Boom(SPOT, 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, null);
        for (int i = 0; i < blasts; i++) {
            Chain.feed(null, null, List.of(tnt));
            if (i < blasts - 1) {
                for (int tick = 0; tick < gap; tick++) {
                    Chain.tick();
                }
            }
        }
        float size = Chain.at(SPOT, false).size();
        Chain.clear();
        return size;
    }

    @Test
    void aBlastAsksTheChainItJoined() {
        Chain.clear();
        Water deep = new Water(1.0F, 66.0, 2.0F, 1.0F, false, 0x3F76E4);
        // At the shore: a big chain on land, and one blast in the water, which the last blast on land is closer to.
        Vec3 shore = SPOT.add(20.0, 0.0, 0.0);
        for (int i = 0; i < 20; i++) {
            Chain.feed(null, null, List.of(new Boom(SPOT, 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, null)));
        }
        Chain.feed(null, null, List.of(new Boom(shore, 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, deep)));
        float land = Chain.at(shore, false).size();
        float water = Chain.at(shore, true).size();
        Chain.clear();
        assertTrue(land > 10.0F, "land " + land);
        assertEquals(4.0F, water, 1.0E-3F);
    }

    @Test
    void aBigBlastIsNotLostInItself() {
        // On its own it smokes for as long as it should, and doesn't make way for a chain that is only itself.
        for (float power : new float[] {4.0F, 12.0F, 16.0F, 48.0F}) {
            assertFalse(Chain.dwarfs(power, power), "power " + power);
        }
        // Many TNT going off as one, as part of hundreds.
        assertTrue(Chain.dwarfs(30.0F, 14.0F));
        assertTrue(Chain.dwarfs(13.0F, 4.0F));
        // In no chain at all.
        Chain.clear();
        assertFalse(Chain.at(SPOT, false).dwarfs(4.0F));
        assertFalse(Chain.at(SPOT, false).hasCloud());
    }

    @Test
    void openGroundIsNoTunnelHoweverBigTheBlast() {
        for (float power : new float[] {4.0F, 12.0F, 14.0F, 16.0F, 48.0F}) {
            double look = Math.min(power * 2.5, 20.0);
            assertFalse(Openness.blocked(look, look, power), "power " + power);
            assertFalse(Openness.blocked(look + 0.25, look, power), "power " + power);
            assertTrue(Openness.blocked(2.0, look, power), "power " + power);
        }
        // A wall further off than the fire goes is no wall.
        assertFalse(Openness.blocked(8.0, 10.0, 4.0F));
    }

    @Test
    void slowMachinesNeverAddUpToAMushroomCloud() {
        // One TNT every second or more, for minutes. (Reaching BIG would surge, which can't be done without a level.)
        for (int gap : new int[] {20, 30, 40}) {
            assertTrue(chainOf(200, gap) < Chain.BIG, "gap " + gap);
        }
        // TNT setting off TNT keeps all its energy: 26 are just short of a surge, and one more makes it.
        for (int gap : new int[] {1, 5, 15}) {
            assertEquals(Math.cbrt(26 * 64.0), chainOf(26, gap), 1.0E-3, "gap " + gap);
        }
    }

    @Test
    void stemStaysWholeAfterTheLastBlast() {
        // While blasts feed it, what is at the foot gets to the cap.
        float fed = 0.0F;
        for (int i = 0; i < 80; i++) {
            fed = MushroomCloud.drawnUp(fed, 0, 1.0F);
        }
        assertEquals(1.0F, fed);
        // After the last one, billows that joined at different times stay strung out from the foot to the cap.
        float last = 1.0F;
        for (int joined = 0; joined < MushroomCloud.STEM_FED; joined += 10) {
            float risen = 0.0F;
            for (int quiet = joined; quiet < 210; quiet++) {
                risen = MushroomCloud.drawnUp(risen, quiet, 1.0F);
            }
            assertTrue(last - risen < 0.2F, "gap in the stem under " + last);
            last = risen;
        }
        assertTrue(last < 0.25F, "stem left the ground: " + last);
    }

    @Test
    void whereTheFirstStemEndsIsHiddenInTheCap() {
        // Even after a single blast, the first billow to come up from the foot, right under the stem it started with, gets there.
        float risen = MushroomCloud.drawnUpFor(BlastEffects.STEM_DELAY, 0.0F);
        for (int age = BlastEffects.STEM_DELAY + 1; age <= MushroomCloud.STEM_FED; age++) {
            risen = MushroomCloud.drawnUp(risen, age, 1.0F);
        }
        for (float power : new float[] {12.0F, 16.0F, 32.0F, 48.0F}) {
            float height = MushroomCloud.heightFor(power, MushroomCloud.STEM_FED, true, 1.0F);
            float underside = height - 0.85F * MushroomCloud.tubeFor(power, MushroomCloud.STEM_FED, true);
            assertTrue(risen * height > underside, "gap under the cap at power " + power);
        }
    }

    @Test
    void aCloudsStemShootsUpFromTheCratersFloor() {
        assertEquals(0.0F, MushroomCloud.shotUp(0));
        for (int age = 0; age < MushroomCloud.SHOOT_UP; age++) {
            assertTrue(MushroomCloud.shotUp(age + 1) > MushroomCloud.shotUp(age));
        }
        // Then each is in its place, and only goes on from there at the stem's own pace.
        assertEquals(1.0F, MushroomCloud.shotUp(MushroomCloud.SHOOT_UP));
        assertEquals(1.0F, MushroomCloud.shotUp(300));
        // It gathers speed and loses it again bit by bit, and never brakes hard as it gets into the cap.
        for (int age = 1; age <= MushroomCloud.SHOOT_UP; age++) {
            float before = MushroomCloud.shotUp(age) - MushroomCloud.shotUp(age - 1);
            float after = MushroomCloud.shotUp(age + 1) - MushroomCloud.shotUp(age);
            assertTrue(before - after < 0.006F, "brakes at tick " + age);
        }
        for (float power : new float[] {12.0F, 16.0F, 32.0F, 48.0F}) {
            double pit = MushroomCloud.craterDepth(power);
            for (float place : new float[] {0.1F, 0.5F, 1.0F}) {
                double last = -pit;
                for (int age = 1; age <= 60; age++) {
                    place = MushroomCloud.drawnUp(place, BlastEffects.STEM_DELAY + age, 1.0F);
                    float risen = place * MushroomCloud.shotUp(age);
                    double y = MushroomCloud.heightFor(power, BlastEffects.STEM_DELAY + age, true, 1.0F) * risen - pit * MushroomCloud.sunk(risen);
                    assertTrue(y > last, "goes down at power " + power + ", tick " + age);
                    last = y;
                }
            }
        }
    }

    @Test
    void theTopOfTheStemGetsIntoTheFireballInTimeToBurn() {
        for (float power : new float[] {12.0F, 16.0F, 32.0F, 48.0F}) {
            for (float nearGround : new float[] {0.4F, 1.0F}) {
                float place = 0.9F;
                int age = 0;
                float up;
                float inside;
                do {
                    age++;
                    int cloudAge = BlastEffects.STEM_DELAY + age;
                    place = MushroomCloud.drawnUp(place, cloudAge, 1.0F);
                    float risen = place * MushroomCloud.shotUp(age);
                    float height = MushroomCloud.heightFor(power, cloudAge, true, nearGround);
                    up = height * risen - (float) MushroomCloud.craterDepth(power) * MushroomCloud.sunk(risen);
                    inside = MushroomCloud.inside(height, MushroomCloud.tubeFor(power, cloudAge, true), nearGround);
                    // It starts well under it, and is dust there.
                    assertTrue(age > 1 || up < inside, "burns in the crater at power " + power);
                } while (up < inside && age < 30);
                // The shortest fire up there lasts about 8 ticks.
                assertTrue(age < MushroomCloud.burnsFor(8), "gets there at tick " + age + " at power " + power);
            }
        }
    }

    @Test
    void blocksBreakingByTheHundredLeaveRoomForTheBlast() {
        BreakLimit limit = new BreakLimit(32, 25);
        long now = 1_000_000L;
        int let = 0;
        for (int i = 0; i < 500; i++) {
            let += limit.hasRoom(now) ? 1 : 0;
        }
        assertEquals(32, let);
        // Blocks broken one at a time, however fast, always get through.
        now += 5_000L;
        for (int i = 0; i < 100; i++) {
            assertTrue(limit.hasRoom(now + i * 50L));
        }
    }

    @Test
    void cloudOutlastsItsLastBillow() {
        // Without its cloud a billow would hang still in the air.
        assertTrue(MushroomCloud.lasts(true, 340, 340));
        assertFalse(MushroomCloud.lasts(true, 341, 340));
        assertTrue(MushroomCloud.lasts(false, 10_000, 340));
    }

    @Test
    void biggerCloudsLingerLonger() {
        for (float power = 12.0F; power < 48.0F; power++) {
            assertTrue(MushroomCloud.lingerScale(power + 1.0F) > MushroomCloud.lingerScale(power));
        }
        assertEquals(0.75F, MushroomCloud.lingerScale(12.0F), 0.02F);
        assertEquals(1.0F, MushroomCloud.lingerScale(24.0F), 0.001F);
        assertEquals(1.34F, MushroomCloud.lingerScale(48.0F), 0.02F);
        assertEquals(MushroomCloud.lingerScale(48.0F), MushroomCloud.lingerScale(200.0F));
    }

    @Test
    void onlyRoofsThatGiveWayLetACloudThrough() {
        // Eight blocks up, stone holds a power 16 blast when it is three thick, but not when it is one; dirt never does.
        double before = 16.0 - 8.0 * Openness.toll(-1.0F);
        assertTrue(before - Openness.toll(6.0F) > 0.0);
        assertTrue(before - 3.0 * Openness.toll(6.0F) < 0.0);
        assertTrue(before - 3.0 * Openness.toll(0.5F) > 0.0);
    }

    @Test
    void onlyTheTopOfAStemBurns() {
        RandomSource random = RandomSource.create(7L);
        assertEquals(0, MushroomCloud.stemFireTicks(random, 0.0F, BlastProfile.USUAL));
        assertEquals(0, MushroomCloud.stemFireTicks(random, 0.4F, BlastProfile.USUAL));
        assertTrue(MushroomCloud.stemFireTicks(random, 1.0F, BlastProfile.USUAL) >= 8);
        assertTrue(MushroomCloud.stemHeat(0.6F) < MushroomCloud.stemHeat(0.8F));
        assertEquals(1.0F, MushroomCloud.stemHeat(1.0F), 1.0E-5F);
    }

    @Test
    void aCloudsStemIsWidestAtItsFoot() {
        float narrowest = 1.0F;
        for (int i = 0; i <= 100; i++) {
            narrowest = Math.min(narrowest, MushroomCloud.waist(i / 100.0F));
        }
        assertTrue(MushroomCloud.waist(0.0F) > 2.0F * narrowest);
        assertTrue(MushroomCloud.waist(1.0F) > narrowest);
        assertTrue(MushroomCloud.waist(0.0F) > MushroomCloud.waist(1.0F));
        assertEquals(1.0F, MushroomCloud.stemBillow(1.0F));
    }

    @Test
    void theFootOfAStemIsMostlyDust() {
        assertTrue(MushroomCloud.stemGround(BlastProfile.USUAL) > 0.5F);
        assertTrue(MushroomCloud.stemGround(BlastProfile.USUAL) <= 0.85F);
        assertEquals(0xC0A080, MushroomCloud.stemColor(0xC0A080, 0x202020, 0.0F));
        assertEquals(0x202020, MushroomCloud.stemColor(0xC0A080, 0x202020, 1.0F));
    }

    @Test
    void stemsGrowWiderWithPower() {
        for (float power = 8.0F; power < 32.0F; power++) {
            assertTrue(MushroomCloud.stemWidth(power + 1.0F, 1.0F) > MushroomCloud.stemWidth(power, 1.0F));
        }
        assertEquals(1.0F, MushroomCloud.stemWidth(48.0F, 1.0F));
        assertTrue(MushroomCloud.stemWidth(16.0F, 0.0F) < MushroomCloud.stemWidth(16.0F, 1.0F));
    }

    @Test
    void onlyDeepWaterSubmerges() {
        assertFalse(Chain.isSubmerged(null));
        assertFalse(Chain.isSubmerged(new Water(0.5F, 64.0, 0.0F, 1.0F, false, 0x3F76E4)));
        assertTrue(Chain.isSubmerged(new Water(0.6F, 64.0, 1.0F, 1.0F, false, 0x3F76E4)));
    }

    @Test
    void surgeRadiusIsMonotonicAcrossBigThresholdAndBillowSizeSoftens() {
        // A single power-12 surge must not shrink below power-11's non-surge radius.
        assertTrue(BlastEffects.surgeRadius(12.0F, true) >= 12.0F);
        assertTrue(BlastEffects.surgeRadius(32.0F, true) > BlastEffects.surgeRadius(16.0F, true));
        assertEquals(40.0F, BlastEffects.surgeRadius(48.0F, true), 1.0E-5F);
        // Multi-blast chains still scale at 0.8x visual size.
        assertEquals(12.0F * 0.8F, BlastEffects.surgeRadius(12.0F, false), 1.0E-5F);

        // Mushroom cloud billow quad scale stays linear to 24, then softens gently while staying monotonic.
        assertEquals(12.0F, MushroomCloud.billowScale(12.0F), 1.0E-5F);
        assertEquals(24.0F, MushroomCloud.billowScale(24.0F), 1.0E-5F);
        assertTrue(MushroomCloud.billowScale(32.0F) > 24.0F && MushroomCloud.billowScale(32.0F) < 32.0F);
        assertTrue(MushroomCloud.billowScale(48.0F) > MushroomCloud.billowScale(32.0F) && MushroomCloud.billowScale(48.0F) < 48.0F);
    }

    @Test
    void fireballsAreLivelierTheBiggerTheyAre() {
        // A TNT stays quick, and right below a mushroom cloud is the most there is.
        assertTrue(BlastEffects.lively(4.0F) < 0.25F);
        for (float radius = 2.0F; radius < 11.0F; radius++) {
            assertTrue(BlastEffects.lively(radius + 1.0F) > BlastEffects.lively(radius));
        }
        assertEquals(1.0F, BlastEffects.lively(11.0F));
        // Some of it burns longest, and most of it doesn't.
        Vec3[] spots = {new Vec3(0.0, 1.0, 0.0), new Vec3(1.0, 0.0, 0.0)};
        assertEquals(1.0F, BlastEffects.hot(new Vec3(0.0, 1.0, 0.0), spots));
        assertEquals(0.0F, BlastEffects.hot(new Vec3(-1.0, 0.0, 0.0), spots));
    }

    @Test
    void churnOnlyStirsTheSmoke() {
        double[] eddies = {0.4, 2.1, 5.0};
        double h = 1.0E-4;
        for (int i = 0; i < 200; i++) {
            double x = Math.sin(i * 1.7);
            double y = Math.sin(i * 2.3);
            double z = Math.sin(i * 3.1);
            assertTrue(Roll.churned(x, y, z, i, eddies).length() < 1.45);
            // As much goes into any spot as comes out of it, so it makes neither clumps nor holes.
            double gathers = Roll.churned(x + h, y, z, i, eddies).x - Roll.churned(x - h, y, z, i, eddies).x
                + Roll.churned(x, y + h, z, i, eddies).y - Roll.churned(x, y - h, z, i, eddies).y
                + Roll.churned(x, y, z + h, i, eddies).z - Roll.churned(x, y, z - h, i, eddies).z;
            assertEquals(0.0, gathers / (2.0 * h), 1.0E-6);
        }
    }

    @Test
    void nothingBelowAMushroomCloudHasAStem() {
        for (float radius = 1.0F; radius < Chain.BIG; radius += 0.5F) {
            assertEquals(0.0F, BlastEffects.bloom(radius, 0.0F), "power " + radius);
        }
        // Under a roof that holds, a bigger one still does, less so the less room it has.
        assertEquals(1.0F, BlastEffects.bloom(Chain.BIG, 0.0F));
        assertTrue(BlastEffects.bloom(16.0F, 0.5F) < 1.0F);
        assertEquals(0.0F, BlastEffects.bloom(16.0F, 1.0F));
    }

    @Test
    void stemReachesTheFireballButNeverOvertakesIt() {
        for (float radius = Chain.BIG; radius <= Boom.MAX_RADIUS; radius++) {
            float scale = BlastEffects.fireballRadius(radius) / 4.0F;
            float bloom = BlastEffects.bloom(radius, 0.0F);
            double top = BlastEffects.stemRise(scale, bloom);
            // Slower and it is left behind as a cloud of its own; faster and it pokes out of the top.
            assertTrue(top >= BlastEffects.fireballRise(scale, 1.0, bloom, 0.5, false));
            assertTrue(top < BlastEffects.fireballRise(scale, 0.0, bloom, 0.0, false));
        }
    }

    @Test
    void cratersOfEverySizeSmokeInOneColour() {
        int soot = BlastProfile.USUAL.smoke().color();
        int dust = 0xC0A080;
        int wisp = BlastEffects.smoulderColor(BlastProfile.USUAL, dust);
        // Between the smoke of the fireball and the dust of the stem.
        int fireball = BlastEffects.mix(soot, dust, BlastProfile.USUAL.smoke().ground());
        int stem = BlastEffects.mix(soot, dust, MushroomCloud.stemGround(BlastProfile.USUAL));
        assertTrue((wisp >> 16 & 255) > (fireball >> 16 & 255) + 20);
        assertTrue((wisp >> 16 & 255) < (stem >> 16 & 255) - 20);
    }

    @Test
    void aCraterSmokesFromTheGroundHoweverHighTheBlastWas() {
        Vec3 center = new Vec3(0.5, 73.0, 0.5);
        assertEquals(64.0, smoulderOver(center, 64.0).ground);
        // Not known, up against a wall, or dug into a hillside: right by the blast.
        assertEquals(73.0, smoulderOver(center, Double.NaN).ground);
        assertEquals(73.0, smoulderOver(center, Double.NEGATIVE_INFINITY).ground);
        assertEquals(73.0, smoulderOver(center, 75.0).ground);
    }

    private static BlastEffects.Smoulder smoulderOver(Vec3 center, double floor) {
        return new BlastEffects.Smoulder(center, floor, 16.0F, 1.0F, 0xC0A080, BlastProfile.USUAL, 0, Double.NaN, RandomSource.create(1L));
    }

    @Test
    void cratersSmokeUnevenlyFromAFewSpots() {
        assertTrue(BlastEffects.smoulderSpots(16.0F) > BlastEffects.smoulderSpots(4.0F));
        RandomSource random = RandomSource.create(3L);
        for (float power : new float[]{1.0F, 4.0F, 11.0F, 20.0F}) {
            int ticks = 30 + (int) (power * 7.0F);
            double steady = 0.0;
            for (int age = 0; age < ticks; age++) {
                steady += BlastEffects.smoulderRate(age, ticks);
            }
            double sum = 0.0;
            for (int run = 0; run < 400; run++) {
                List<BlastEffects.Vent> vents = BlastEffects.vents(power, ticks, random);
                assertEquals(BlastEffects.smoulderSpots(power), vents.size());
                assertTrue(Math.hypot(vents.getFirst().x(), vents.getFirst().z()) > 0.3);
                double all = 0.0;
                double strongest = 0.0;
                for (BlastEffects.Vent vent : vents) {
                    assertTrue(Math.hypot(vent.x(), vent.z()) <= 0.62);
                    assertTrue(vent.start() >= 0 && vent.start() + vent.length() <= ticks);
                    double own = 0.0;
                    for (int age = 0; age < ticks; age++) {
                        own += vent.rate(age, 0, ticks);
                    }
                    all += own;
                    if (vent == vents.getFirst()) {
                        strongest = own;
                    }
                    // A stem only comes before all that: it smokes a little under that, and then as it would without one.
                    double early = 0.0;
                    for (int age = 0; age < 50; age++) {
                        early += vent.rate(age, 50, ticks);
                        assertTrue(vent.rate(age, 50, ticks) <= 2.01F * vent.share());
                    }
                    assertTrue(early > 0.4 * 42 * vent.share());
                    for (int age = 16; age < ticks - vent.start(); age++) {
                        assertEquals(vent.rate(vent.start() + age, 0, ticks), vent.rate(50 + vent.start() + age, 50, ticks), 1.0E-5F);
                    }
                }
                // However unlucky, one of them always gives off enough to see.
                assertTrue(strongest > 0.2 * steady);
                sum += all / steady;
            }
            // Uneven, but no more or less smoke than a steady crater would give off.
            assertEquals(1.0, sum / 400, 0.15);
        }
        // It goes in to the foot of a stem while that draws, and rises by itself where there is none.
        assertEquals(1.0F, BlastEffects.pull(0, 50));
        assertEquals(0.5F, BlastEffects.pull(25, 50));
        assertEquals(0.0F, BlastEffects.pull(50, 50));
        assertEquals(0.0F, BlastEffects.pull(0, 0));
        // Under a mushroom cloud within a second, and by itself before the stem has run quite dry, and in time for the cloud to be there still.
        assertTrue(MushroomCloud.SMOKES + 8 < 20);
        assertTrue(MushroomCloud.SMOULDERS > MushroomCloud.STEM_FED / 2 && MushroomCloud.SMOULDERS < MushroomCloud.STEM_FED);
    }

    @Test
    void aStemIsWidestAtTheFoot() {
        for (int i = 0; i < 10; i++) {
            assertTrue(BlastEffects.stemReach(i / 10.0F) > BlastEffects.stemReach((i + 1) / 10.0F));
        }
        assertEquals(0.0F, BlastEffects.stemStart(0.0F));
        assertEquals(1.0F, BlastEffects.stemStart(1.0F));
    }

    @Test
    void smokeLastsLongerTheBiggerTheBlast() {
        // TNT, and anything smaller, is over quickly.
        assertEquals(1.0F, BlastEffects.lasting(2.0F, 0.0F));
        assertEquals(1.0F, BlastEffects.lasting(4.0F, 0.0F));
        float before = 1.0F;
        for (float radius = 5.0F; radius <= Chain.BIG; radius++) {
            float lasting = BlastEffects.lasting(radius, 0.0F);
            // Every step shows, and none of them is a jump.
            assertTrue(lasting - before > 0.05F && lasting - before < 0.3F, "power " + radius + ": " + before + " to " + lasting);
            before = lasting;
        }
        // Longer still where it would raise a mushroom cloud, but can't.
        assertEquals(2.3F, BlastEffects.lasting(Chain.BIG, 1.0F), 1.0E-5F);
    }

    @Test
    void anUpdraftDrawsDustFromTheCraterUpToTheFireball() {
        for (float radius = Chain.BIG; radius <= Boom.MAX_RADIUS; radius++) {
            float scale = BlastEffects.fireballRadius(radius) / 4.0F;
            float bloom = BlastEffects.bloom(radius, 0.0F);
            double pit = 1.0 + 0.38 * radius;
            int lifetime = (int) (58 * BlastEffects.lasting(radius, bloom));
            double width = BlastEffects.fireballRadius(radius) * MushroomCloud.stemWidth(radius, 1.0F);
            Updraft updraft = new Updraft(0.0, 0.0, 0.5, width, 0.4 * scale, BlastEffects.stemRise(scale, bloom), lifetime);
            updraft.from(-pit);
            // What it starts with, from the foot up, and then what joins it there: how high, how far out, and since when.
            List<double[]> puffs = new ArrayList<>();
            for (int i = 0; i <= 20; i++) {
                float high = BlastEffects.stemStart(i / 20.0F);
                puffs.add(new double[] {-pit + high * (pit + 0.5), width * BlastEffects.stemReach(high), 0});
            }
            double[] first = puffs.getFirst();
            float owed = 0.0F;
            for (int tick = 1; tick < lifetime; tick++) {
                for (double[] puff : puffs) {
                    Vec3 way = updraft.carry(puff[1], puff[0], 0.0, tick);
                    assertTrue(way.y > 0.0 && way.x <= 0.0, "up and in at power " + radius + ", tick " + tick);
                    // Nothing overtakes the top.
                    assertTrue(puff[0] <= updraft.top() + 1.0E-6);
                    puff[0] += way.y;
                    puff[1] += way.x;
                }
                for (owed += BlastEffects.stemJoins(tick); owed >= 1.0F; owed--) {
                    puffs.add(new double[] {-pit, width * BlastEffects.stemReach(0.0F), tick});
                }
                double[] heights = puffs.stream().mapToDouble(puff -> puff[0]).sorted().toArray();
                for (int i = 1; i < heights.length; i++) {
                    assertTrue(heights[i] - heights[i - 1] < 1.5, "gap in the stem at power " + radius + ", tick " + tick);
                }
                // The foot stands on the crater's floor for as long as the crater has dust to give.
                assertTrue(tick >= BlastEffects.STEM_FED - 10 || heights[0] + pit < 0.75, "foot off the floor at power " + radius + ", tick " + tick);
                if (tick == 40) {
                    assertTrue(updraft.high(first[0]) > 0.6F, "dust still low down at power " + radius);
                }
            }
            assertEquals(width * BlastEffects.stemReach(updraft.high(first[0])), first[1], width * 0.03);
        }
    }

    @Test
    void anUpdraftLeavesAloneWhatHasStrayed() {
        Updraft updraft = new Updraft(0.0, 0.0, 10.0, 8.0, 0.1, 0.1, 100);
        updraft.from(0.0);
        assertTrue(updraft.carry(1.0, 5.0, 0.0, 1).x < 0.0);
        // As along the roof of a cave.
        assertEquals(0.0, updraft.carry(6.0, 5.0, 0.0, 1).x);
        assertEquals(0.0, updraft.carry(0.0, 10.0, 0.0, 1).x);
    }

    @Test
    void lessAndLessDustJoinsAStem() {
        float sum = 0.0F;
        for (int late = 0; late < BlastEffects.STEM_FED; late++) {
            assertTrue(BlastEffects.stemJoins(late) > BlastEffects.stemJoins(late + 1));
            sum += BlastEffects.stemJoins(late);
        }
        assertEquals(0.0F, BlastEffects.stemJoins(BlastEffects.STEM_FED));
        assertTrue(sum > 60.0F && sum < 100.0F);
    }

    @Test
    void capBillowsLeaveNoPartOfTheCapBare() {
        int sectors = 9;
        int rings = 6;
        int billows = MushroomCloud.capTarget(12.0F, 1.0F);
        RandomSource random = RandomSource.create(5L);
        for (int cloud = 0; cloud < 50; cloud++) {
            float around = random.nextFloat();
            float start = random.nextFloat();
            // From the first billow, and from the middle of a long chain that replaces its worn out ones.
            for (int from : new int[] {0, 1000}) {
                boolean[] filled = new boolean[sectors * rings];
                for (int n = from; n < from + billows; n++) {
                    int sector = (int) (MushroomCloud.aroundFor(n, around) / Mth.TWO_PI * sectors) % sectors;
                    int ring = (int) (MushroomCloud.startFor(n, start) / Mth.TWO_PI * rings) % rings;
                    filled[sector * rings + ring] = true;
                }
                for (boolean part : filled) {
                    assertTrue(part);
                }
            }
        }
    }

    @Test
    void aCloudBurstsOutWholeBeforeItChurns() {
        assertEquals(0.0F, MushroomCloud.churn(5, 8.0F));
        assertTrue(MushroomCloud.churn(20, 8.0F) > 0.0F);
        // Never so far that a billow, about half as wide as the ring is thick, leaves a hole behind.
        assertTrue(MushroomCloud.churn(300, 8.0F) < 8.0F * 0.25F);
    }

    @Test
    void burstMushroomCloudExpandsFromFireballIntoCapAndScalesBurn() {
        // Single high-power blasts and tight same-tick stacks launch as unified burst fireballs; scattered or multi-tick chains do not.
        assertTrue(Chain.isBurst(0, 12.0F, 12.0F, 0.0));
        assertTrue(Chain.isBurst(0, 32.0F, 32.0F, 30.0));
        assertTrue(Chain.isBurst(0, 4.0F, 12.0F, 4.0));
        assertFalse(Chain.isBurst(0, 4.0F, 12.0F, 20.0));
        assertFalse(Chain.isBurst(3, 12.0F, 12.0F, 0.0));

        // Burst cap starts low as a fast-expanding fireball sphere (ring << tube), then grows monotonically into the rising cap.
        for (float size : new float[] {12.0F, 24.0F, 32.0F, 48.0F}) {
            assertTrue(MushroomCloud.ringFor(size, 2.0F, true) < MushroomCloud.tubeFor(size, 2.0F, true) * 0.25F);
            assertTrue(MushroomCloud.capReach(size, 5.0F, true) > MushroomCloud.capReach(size, 5.0F, false));
            assertTrue(MushroomCloud.capReach(size, 15.0F, true) > MushroomCloud.capReach(size, 5.0F, true));
            assertTrue(MushroomCloud.capReach(size, 60.0F, true) > MushroomCloud.capReach(size, 15.0F, true));
            assertTrue(MushroomCloud.heightFor(size, 30.0F, true, 1.0F) > MushroomCloud.heightFor(size, 4.0F, true, 1.0F));
        }

        // Cap burn duration scales up with power from a brisker power-12 cool-down to full incandescent burn at power 32+.
        assertEquals(0.65F, MushroomCloud.burnScale(12.0F), 1.0E-5F);
        assertEquals(1.0F, MushroomCloud.burnScale(32.0F), 1.0E-5F);
        assertTrue(MushroomCloud.burnScale(48.0F) > MushroomCloud.burnScale(32.0F));
    }

    @Test
    void buoyantFireballRisesIntoPlumeAndCraterSmoulderTrailsBehind() {
        // Without buoyancy, vertical drag matches the existing yd * drag decay.
        assertEquals(0.72, PuffParticle.nextVerticalSpeed(1.0, 0.72, 0.0, 5, 60), 1.0E-6);
        // With buoyancy, strong initial burst still brakes via drag, then settles into a steady cooling rise.
        double braked = PuffParticle.nextVerticalSpeed(1.0, 0.72, 0.14, 1, 60);
        assertTrue(braked > 0.72 && braked < 0.85);
        double hotRise = PuffParticle.nextVerticalSpeed(0.0, 0.72, 0.14, 5, 60);
        double coolRise = PuffParticle.nextVerticalSpeed(0.0, 0.72, 0.14, 55, 60);
        assertTrue(hotRise > coolRise && coolRise > 0.0);

        // Hotter fireball core rises faster than its outer rim, larger blasts rise faster, and tunnel jets stay lower.
        double coreTnt = BlastEffects.fireballRise(1.0F, 0.0, 0.0F, 0.5, false);
        double rimTnt = BlastEffects.fireballRise(1.0F, 1.0, 0.0F, 0.5, false);
        double coreCharged = BlastEffects.fireballRise(1.5F, 0.0, 0.0F, 0.5, false);
        double tunnelTnt = BlastEffects.fireballRise(1.0F, 0.0, 0.0F, 0.5, true);
        assertTrue(coreTnt > rimTnt);
        assertTrue(coreCharged > coreTnt);
        assertTrue(tunnelTnt < coreTnt);

        // Crater smoulder holds back during the initial fireball burst, ramps in smoothly, and fades to zero.
        assertEquals(0.0F, BlastEffects.smoulderRate(0, 58), 1.0E-6F);
        assertEquals(0.0F, BlastEffects.smoulderRate(7, 58), 1.0E-6F);
        assertTrue(BlastEffects.smoulderRate(15, 58) > BlastEffects.smoulderRate(8, 58));
        assertTrue(BlastEffects.smoulderRate(45, 58) < BlastEffects.smoulderRate(15, 58));
        assertEquals(0.0F, BlastEffects.smoulderRate(58, 58), 1.0E-6F);
    }

    @Test
    void visualSizeIsMonotonicAcrossPower11ToPower12Threshold() {
        // Vanilla blasts up to charged creeper keep their exact fireball radius; power 7..11 softens smoothly.
        assertEquals(4.0F, BlastEffects.fireballRadius(4.0F), 1.0E-5F);
        assertEquals(6.0F, BlastEffects.fireballRadius(6.0F), 1.0E-5F);
        assertTrue(BlastEffects.fireballRadius(11.0F) > 6.0F && BlastEffects.fireballRadius(11.0F) < 9.0F);

        // Power-12 mushroom cloud scale lifts above power-11's softened fireball while staying 1:1 at power 32 and growing to 48.
        assertEquals(18.0F, MushroomCloud.cloudScale(12.0F), 1.0E-5F);
        assertEquals(32.0F, MushroomCloud.cloudScale(32.0F), 1.0E-5F);
        assertTrue(MushroomCloud.cloudScale(48.0F) > MushroomCloud.cloudScale(32.0F));
        // Mature power-12 mushroom cap clearly exceeds power-11's non-cloud fireball travel.
        float power11Reach = BlastEffects.fireballRadius(11.0F) * (0.30F / (1.0F - 0.72F));
        assertTrue(MushroomCloud.capReach(12.0F, 15.0F, true) > power11Reach);
        assertTrue(MushroomCloud.capReach(12.0F, 40.0F, true) > power11Reach * 1.2F);
        // But not by so much that it looks like another kind of blast altogether.
        assertTrue(MushroomCloud.capReach(12.0F, 40.0F, true) < power11Reach * 1.4F);
        for (float size = 12.0F; size < 48.0F; size++) {
            assertTrue(MushroomCloud.cloudScale(size + 1.0F) > MushroomCloud.cloudScale(size));
        }
        // What only a huge blast had fades in on the way there, and vanilla's own blasts get none of it.
        assertEquals(0.0F, Chain.nearBig(7.0F));
        assertTrue(Chain.nearBig(9.0F) > 0.0F && Chain.nearBig(9.0F) < Chain.nearBig(11.0F));
        assertEquals(1.0F, Chain.nearBig(Chain.BIG));
    }

    @Test
    void stemStandsOnTheCraterFloor() {
        // The foot lies on the floor, the top is where it would be without a crater, and nothing in between overtakes.
        assertEquals(1.0F, MushroomCloud.sunk(0.0F));
        assertEquals(0.0F, MushroomCloud.sunk(1.0F));
        for (float risen = 0.0F; risen < 0.99F; risen += 0.01F) {
            assertTrue(MushroomCloud.sunk(risen + 0.01F) < MushroomCloud.sunk(risen));
        }
        // As deep as power 12, 16 and 32 dig in earth (see Crater), but not on and on into a cave.
        assertTrue(MushroomCloud.craterDepth(12.0F) >= 7.0 && MushroomCloud.craterDepth(12.0F) < 10.0);
        assertTrue(MushroomCloud.craterDepth(16.0F) >= 9.0 && MushroomCloud.craterDepth(16.0F) < 12.0);
        assertTrue(MushroomCloud.craterDepth(32.0F) >= 14.0 && MushroomCloud.craterDepth(32.0F) < 18.0);
        // From a blast on the ground it stands in the crater, from one above it on the ground, and where that isn't known at the blast.
        assertEquals(64.0 - MushroomCloud.craterDepth(12.0F), MushroomCloud.lowest(64.0, 64.0, 12.0F));
        assertEquals(50.0 - MushroomCloud.craterDepth(12.0F), MushroomCloud.lowest(64.0, 50.0, 12.0F));
        assertEquals(64.0, MushroomCloud.lowest(64.0, Double.NaN, 12.0F));
    }

    @Test
    void theGroundHasLessOfAPartTheHigherABlastIs() {
        for (float power : new float[] {4.0F, 12.0F, 16.0F, 48.0F}) {
            assertEquals(1.0F, Ground.near(0.0, power));
            assertEquals(1.0F, Ground.near(-3.0, power));
            assertEquals(1.0F, Ground.near(power * 0.4, power), 1.0E-5F);
            assertEquals(0.0F, Ground.near(power * 1.5, power), 1.0E-5F);
            float last = 1.0F;
            for (double high = 0.0; high < power * 1.6; high += power * 0.05) {
                float near = Ground.near(high, power);
                assertTrue(near <= last && last - near < 0.1F, "sudden change at " + high);
                last = near;
            }
        }
        // Nothing below as far as it matters, and not known: most blasts are on the ground.
        assertEquals(0.0F, Ground.near(Double.POSITIVE_INFINITY, 4.0F));
        assertEquals(1.0F, Ground.near(Double.NaN, 4.0F));
        // Up there a cloud swells round the blast and climbs less.
        assertTrue(MushroomCloud.heightFor(16.0F, 5.0F, true, 0.0F) < MushroomCloud.heightFor(16.0F, 5.0F, true, 1.0F) * 0.5F);
        assertTrue(MushroomCloud.heightFor(16.0F, 100.0F, true, 0.0F) < MushroomCloud.heightFor(16.0F, 100.0F, true, 0.5F));
        assertTrue(MushroomCloud.heightFor(16.0F, 100.0F, true, 0.5F) < MushroomCloud.heightFor(16.0F, 100.0F, true, 1.0F));
    }

    @Test
    void fireballsRollMoreTheBiggerTheyAre() {
        // Tiny blasts barely curl, TNT gets a gentle hint, power 9 a little more, and none rolls less than a smaller one.
        float tiny = Roll.strength(1.0F, 0.0F, 1.0F, 1.0F);
        float tnt = Roll.strength(4.0F, 0.0F, 1.0F, 1.0F);
        float nine = Roll.strength(9.0F, 0.0F, 1.0F, 1.0F);
        assertTrue(tiny > 0.0F && tiny < tnt);
        assertTrue(tnt > 0.08F && tnt < 0.16F);
        assertTrue(nine > tnt && nine <= 0.3F);
        for (float radius = 1.0F; radius < Chain.BIG; radius++) {
            assertTrue(Roll.strength(radius + 1.0F, 0.0F, 1.0F, 1.0F)
                >= Roll.strength(radius, 0.0F, 1.0F, 1.0F), "power " + radius);
        }
        // Only one that would raise a mushroom cloud, but can't, rolls like one.
        assertEquals(1.0F, Roll.strength(Chain.BIG, BlastEffects.bloom(Chain.BIG, 0.0F), 1.0F, 1.0F));
        // High in the air blasts roll more gently, and in a tunnel or under water not at all.
        assertTrue(Roll.strength(4.0F, 0.0F, 1.0F, 0.0F) < tnt);
        assertEquals(0.0F, Roll.strength(4.0F, 0.0F, 0.0F, 1.0F));
        // Not while the blast still throws them, never faster than a mushroom cloud, and small blasts lose coherence sooner.
        assertEquals(0.0F, Roll.turn(5, 1.0F, 1.0F));
        for (int age = 0; age < 200; age++) {
            assertTrue(Roll.turn(age, 1.0F, 1.0F) <= MushroomCloud.rolling(age));
        }
        assertTrue(Roll.turn(50, 0.2F, 0.0F) < Roll.turn(50, 0.2F, 1.0F) * 0.5F);
        // Up through the middle, out over the top, down the outside, in underneath.
        assertTrue(Roll.around(1.0, 0.0, 4.0, 0.05)[1] > 0.0);
        assertTrue(Roll.around(4.0, 3.0, 4.0, 0.05)[0] > 0.0);
        assertTrue(Roll.around(7.0, 0.0, 4.0, 0.05)[1] < 0.0);
        assertTrue(Roll.around(4.0, -3.0, 4.0, 0.05)[0] < 0.0);
        // The top doesn't part in the middle.
        assertEquals(0.0, Roll.around(0.0, 3.0, 4.0, 0.05)[0]);
        // What strays far off comes back.
        assertTrue(Roll.around(16.0, 0.0, 4.0, 0.05)[0] < 0.0);
        assertTrue(Roll.around(4.0, 12.0, 4.0, 0.05)[1] < 0.0);
        // What is drawn in underneath stops at the axis.
        assertTrue(Roll.around(0.1, -4.0, 4.0, 0.5)[0] >= -0.1);
    }

    @Test
    void shockwaveShellHasNoHorizonSeamAndSmokeLightensAsItThins() {
        // Dry shockwave opacity is continuous across the horizon and lower band for all ground heights.
        for (float nearGround : new float[] {0.0F, 0.5F, 0.9F, 1.0F}) {
            float prev = Shockwave.Falloff.dryLow(-1.0F, nearGround);
            for (int step = -99; step <= 100; step++) {
                float oy = step / 100.0F;
                float now = Shockwave.Falloff.dryLow(oy, nearGround);
                assertTrue(Math.abs(now - prev) < 0.05F, "seam at oy=" + oy + ", nearGround=" + nearGround);
                prev = now;
            }
        }
        assertEquals(Shockwave.Falloff.dryLow(0.5F, 0.0F), Shockwave.Falloff.dryLow(-0.5F, 0.0F), 1.0E-5F);
        assertEquals(0.0F, Shockwave.Falloff.dryLow(-0.4F, 1.0F), 1.0E-5F);

        // Smoke keeps its rich colour while whole, then lightens gradually as it frays.
        assertEquals(0.0F, PuffParticle.fadeLift(0.0F), 1.0E-6F);
        assertEquals(0.0F, PuffParticle.fadeLift(0.3F), 1.0E-6F);
        assertTrue(PuffParticle.fadeLift(0.65F) > 0.0F && PuffParticle.fadeLift(0.65F) < PuffParticle.fadeLift(1.0F));
        assertTrue(PuffParticle.fadeLift(1.0F) > 0.3F && PuffParticle.fadeLift(1.0F) <= 0.5F);
    }
}
