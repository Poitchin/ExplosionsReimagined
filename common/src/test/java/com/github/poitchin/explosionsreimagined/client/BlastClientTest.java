package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        Boom tnt = new Boom(SPOT, 4.0F, false, BlastProfile.USUAL, null, null, null);
        for (int i = 0; i < blasts; i++) {
            Chain.feed(null, null, List.of(tnt));
            if (i < blasts - 1) {
                for (int tick = 0; tick < gap; tick++) {
                    Chain.tick();
                }
            }
        }
        float size = Chain.near(SPOT).size();
        Chain.clear();
        return size;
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
            fed = MushroomCloud.drawnUp(fed, 0);
        }
        assertEquals(1.0F, fed);
        // After the last one, billows that joined at different times stay strung out from the foot to the cap.
        float last = 1.0F;
        for (int joined = 0; joined < MushroomCloud.STEM_FED; joined += 10) {
            float risen = 0.0F;
            for (int quiet = joined; quiet < 210; quiet++) {
                risen = MushroomCloud.drawnUp(risen, quiet);
            }
            assertTrue(last - risen < 0.2F, "gap in the stem under " + last);
            last = risen;
        }
        assertTrue(last < 0.25F, "stem left the ground: " + last);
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
        // The longest billow lives 339 ticks, times linger; without its cloud it would hang still in the air.
        for (float linger : new float[] {0.7F, 1.0F, 1.5F}) {
            assertTrue(MushroomCloud.lasts(true, (int) (339 * linger), linger));
            assertFalse(MushroomCloud.lasts(true, (int) (339 * linger) + 5, linger));
        }
        assertTrue(MushroomCloud.lasts(false, 10_000, 1.0F));
    }

    @Test
    void skyClearanceAndSubmersionScaleForHighPowerBlasts() {
        assertEquals(9.0, Chain.skyClearance(12.0F), 1.0E-6);
        assertEquals(24.0, Chain.skyClearance(32.0F), 1.0E-6);
        assertEquals(24.0, Chain.skyClearance(64.0F), 1.0E-6);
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
    void stemReachesTheFireballButNeverOvertakesIt() {
        for (float radius = 9.0F; radius <= Chain.BIG; radius++) {
            float scale = BlastEffects.fireballRadius(radius) / 4.0F;
            float bloom = Chain.nearBig(radius);
            double top = BlastEffects.stemRise(scale, 1.0F, bloom);
            // Slower and it is left behind as a cloud of its own; faster and it pokes out of the top.
            assertTrue(top >= BlastEffects.fireballRise(scale, 1.0, bloom, 0.5, false));
            assertTrue(top < BlastEffects.fireballRise(scale, 0.0, bloom, 0.0, false));
            // The foot stays in the crater, and everything between is spread evenly.
            assertTrue(BlastEffects.stemRise(scale, 0.0F, bloom) < top * 0.05);
            assertEquals(top * 0.5, BlastEffects.stemRise(scale, 0.5F, bloom), 1.0E-6);
        }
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
            assertTrue(MushroomCloud.heightFor(size, 30.0F, true) > MushroomCloud.heightFor(size, 4.0F, true));
        }

        // Cap burn duration scales up with power from a brisker power-12 cool-down to full incandescent burn at power 32+.
        assertEquals(0.65F, MushroomCloud.burnScale(12.0F), 1.0E-5F);
        assertEquals(1.0F, MushroomCloud.burnScale(32.0F), 1.0E-5F);
        assertTrue(MushroomCloud.burnScale(48.0F) > MushroomCloud.burnScale(32.0F));

        // Stem fire cools to pure smoke once the blast has gone quiet.
        RandomSource random = RandomSource.create(7L);
        assertTrue(MushroomCloud.stemFireTicks(random, 0, BlastProfile.USUAL) > 0);
        assertEquals(0, MushroomCloud.stemFireTicks(random, 20, BlastProfile.USUAL));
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
}
