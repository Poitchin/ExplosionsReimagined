package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.explosionsreimagined.blast.Heat;
import com.github.poitchin.explosionsreimagined.blast.HotGround;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ScorchTest {
    @AfterEach
    void reset() {
        Scorch.clear();
    }
    @Test
    void facesTowardBlastScorchWhileBacksOfWallsStayClean() {
        Vec3 center = new Vec3(0.5, 64.5, 0.5);
        // Wall to the east facing west (toward the blast)
        assertTrue(Scorch.orientationFactor(center, 4.0, 64.5, 0.5, Direction.WEST) > 0.9F);
        // Back side of that same wall facing east (away from the blast)
        assertEquals(0.0F, Scorch.orientationFactor(center, 5.0, 64.5, 0.5, Direction.EAST));
        // Flat ground top just outside the crater rim receives soot even slightly above blast centre
        assertTrue(Scorch.orientationFactor(center, 4.5, 65.0, 0.5, Direction.UP) > 0.5F);
    }

    @Test
    void sootAndEmberFadeSmoothlyFromCentreToRim() {
        Vec3 center = new Vec3(0.5, 64.5, 0.5);
        float reach = Scorch.reach(4.0F);
        float innerSoot = Scorch.cornerSoot(center, reach, 42, 0.5, 63.0, 0.5);
        float rimSoot = Scorch.cornerSoot(center, reach, 42, 6.0, 64.5, 0.5);
        float farSoot = Scorch.cornerSoot(center, reach, 42, 20.0, 64.5, 0.5);
        assertTrue(innerSoot > rimSoot);
        assertTrue(rimSoot > 0.0F);
        assertEquals(0.0F, farSoot);

        float innerEmber = Scorch.cornerEmber(center, reach, 42, 0.5, 63.0, 0.5);
        float rimEmber = Scorch.cornerEmber(center, reach, 42, 7.5, 64.5, 0.5);
        assertTrue(innerEmber > 0.5F);
        assertEquals(0.0F, rimEmber);
    }

    @Test
    void emberColourTracksBlastProfileHue() {
        int normal = Scorch.emberColor(BlastProfile.USUAL);
        assertTrue((normal >> 16 & 0xFF) > (normal & 0xFF), "Normal TNT embers should be warm red-orange");

        BlastProfile soul = new BlastProfile(BlastProfile.When.ALWAYS,
            new BlastProfile.Fire(1.0F, 1.0F, Identifier.withDefaultNamespace("fire"), 0x1F4050),
            BlastProfile.Embers.USUAL, BlastProfile.Smoke.USUAL, 1.0F, BlastProfile.Flash.USUAL, BlastProfile.Wave.USUAL,
            BlastProfile.Sound.USUAL, 1.0F, BlastProfile.InWater.USUAL);
        int soulEmber = Scorch.emberColor(soul);
        assertTrue((soulEmber & 0xFF) > (soulEmber >> 16 & 0xFF), "Soul fire embers should be cool cyan-blue");
    }

    @Test
    void reachAndDurationsStayBoundedForHugeBlasts() {
        assertTrue(Scorch.reach(4.0F) > 7.0F);
        assertTrue(Scorch.reach(48.0F) < 43.0F);
        assertTrue(Scorch.holdDuration(40.0F) <= 600);
        assertTrue(Scorch.fadeDuration(40.0F) <= 900);
    }

    /** How wide and deep craters are in soft ground, as measured in the game. */
    @Test
    void embersReachAcrossTheWholeCrater() {
        float[][] craters = {{4.0F, 4.6F, 3.0F}, {12.0F, 11.5F, 7.0F}, {16.0F, 14.4F, 9.0F}, {24.0F, 19.1F, 12.0F}, {32.0F, 23.0F, 14.0F}};
        for (float[] crater : craters) {
            float reach = Scorch.reach(crater[0]);
            assertTrue(reach > crater[1] * 1.5F, "soot past the rim at " + crater[0]);
            assertTrue(Heat.at(crater[2] / reach) > 0.6F, "hot floor at " + crater[0]);
            assertTrue(Heat.at(crater[1] / reach) > 0.0F, "warm rim at " + crater[0]);
        }
    }

    /** The server burns feet without knowing where on each client the veins of embers are: where it does, there must be some. */
    @Test
    void groundThatHurtsGlows() {
        Heat[] heats = {Heat.of(1.0F, 1.0F, 1.0F), Heat.of(0.75F, 0.9F, 0.5F), Heat.of(1.6F, 1.35F, 1.7F)};
        for (float radius : new float[] {3.0F, 4.0F, 8.0F, 16.0F, 32.0F}) {
            Vec3 center = new Vec3(0.5, 64.06, 0.5);
            float reach = Scorch.reach(radius);
            for (Heat heat : heats) {
                int hot = 0;
                int dark = 0;
                for (int seed = 0; seed < 12; seed++) {
                    int wide = (int) Math.ceil(reach * 0.7);
                    for (int x = -wide; x <= wide; x += radius > 8.0F ? 3 : 1) {
                        for (int z = -wide; z <= wide; z += radius > 8.0F ? 3 : 1) {
                            float share = (float) (Heat.distance(center, x + 0.5, 63.0, z + 0.5) / reach);
                            if (Heat.at(share * 0.75F) <= 0.0F) {
                                continue;
                            }
                            float warmest = warmest(center, reach, seed * 7919, x, 63, z);
                            for (float age = 5.0F; age < heat.ticks(radius); age += 10.0F) {
                                if (HotGround.hot(heat, radius, age, share)) {
                                    hot++;
                                    dark += warmest > heat.coldest(age, radius) ? 0 : 1;
                                }
                            }
                        }
                    }
                }
                assertTrue(hot > 0);
                assertTrue(dark < hot * 0.05, "dark but hot");
            }
        }
    }

    private static float warmest(Vec3 center, float reach, int seed, int x, int top, int z) {
        byte[] pixel = new byte[4];
        int[] warmth = new int[256];
        for (int px = 0; px < 16; px++) {
            for (int pz = 0; pz < 16; pz++) {
                double wx = x + (px + 0.5) / 16.0;
                double wz = z + (pz + 0.5) / 16.0;
                pixel[1] = 0;
                Scorch.paint(pixel, 0, 1.0F, Scorch.cornerEmber(center, reach, seed, wx, top, wz), wx * 16.0, top * 16.0, wz * 16.0, seed);
                warmth[pixel[1] & 0xFF]++;
            }
        }
        return Scorch.hottest(warmth);
    }

    /** Flat ground with its top at 64, and a TNT-sized blast on it. */
    private static ScorchSight field() {
        ScorchSight sight = new ScorchSight(-12, 60, -12, 12, 72, 12);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                sight.wholeBlock(x, 63, z);
            }
        }
        return sight;
    }

    @Test
    void openGroundIsFullyInView() {
        ScorchSight sight = field();
        sight.fireball(new Vec3(0.5, 64.06, 0.5), 4.0F);
        for (double x = -9.0; x <= 9.0; x += 0.25) {
            assertEquals(1.0F, sight.exposure(x, 64.06, 3.0), "at " + x);
        }
    }

    @Test
    void wallsHideWhatIsBehindThemButNotTheirFoot() {
        ScorchSight sight = field();
        for (int z = -12; z <= 12; z++) {
            for (int y = 64; y <= 72; y++) {
                sight.wholeBlock(4, y, z);
            }
        }
        sight.fireball(new Vec3(0.5, 64.06, 0.5), 4.0F);
        assertEquals(1.0F, sight.exposure(4.0, 64.06, 0.5));
        assertEquals(0.0F, sight.exposure(5.0, 64.06, 0.5));
        assertEquals(0.0F, sight.exposure(9.0, 64.06, 3.0));
    }

    @Test
    void pillarsCastSoftShadowsAndLowBlocksShortOnes() {
        ScorchSight pillar = field();
        for (int y = 64; y <= 72; y++) {
            pillar.wholeBlock(4, y, 0);
        }
        pillar.fireball(new Vec3(0.5, 64.06, 0.5), 4.0F);
        assertEquals(0.0F, pillar.exposure(5.0, 64.06, 0.5));
        assertEquals(1.0F, pillar.exposure(8.0, 64.06, 5.0));
        boolean partly = false;
        for (double z = 0.5; z <= 5.0; z += 0.25) {
            float seen = pillar.exposure(8.0, 64.06, z);
            partly |= seen > 0.0F && seen < 1.0F;
        }
        assertTrue(partly, "a shadow's edge should be soft");

        ScorchSight slab = field();
        slab.block(4, 64, 0, 0.0, 0.5);
        slab.fireball(new Vec3(0.5, 64.06, 0.5), 4.0F);
        assertTrue(slab.exposure(5.0, 64.06, 0.5) < 0.5F);
        assertEquals(1.0F, slab.exposure(9.0, 64.06, 0.5));
    }

    @Test
    void streaksRunStraightOutFromTheBlast() {
        Vec3 center = new Vec3(0.5, 64.0, 0.5);
        float reach = Scorch.reach(4.0F);
        assertEquals(Scorch.streak(center, reach, 42, 3.5, 64.0, 2.5), Scorch.streak(center, reach, 42, 6.5, 64.0, 4.5), 1.0E-4F);
    }

    @Test
    void stairsAreInTheWayButNotWholeBlocks() {
        ScorchSight sight = field();
        sight.block(4, 64, 0, 0.0, 1.0);
        sight.fireball(new Vec3(0.5, 64.06, 0.5), 4.0F);
        assertFalse(sight.whole(4, 64, 0));
        assertTrue(sight.whole(4, 63, 0));
        assertTrue(sight.exposure(5.0, 64.06, 0.5) < 0.5F);
    }

    @Test
    void marksWithTheirMiddleInTheGroundStillSeeTheSurface() {
        ScorchSight sight = field();
        sight.fireball(new Vec3(0.5, 63.5, 0.5), 4.0F);
        assertEquals(1.0F, sight.exposure(5.0, 64.06, 0.5));
    }

    /** Faces float a hair off their block, so at an outer edge they have to reach a little further to meet. */
    @Test
    void facesMeetAtOuterEdgesOnly() {
        ScorchSight sight = field();
        AABB whole = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
        BlockPos inGround = new BlockPos(3, 63, 3);
        assertEquals(0.0F, Scorch.overhang(sight, inGround, whole, true, Set.of(), 0, true));
        assertEquals(0.0F, Scorch.overhang(sight, inGround, whole, true, Set.of(), 2, false));
        sight.wholeBlock(3, 64, 3);
        BlockPos onTop = inGround.above();
        assertTrue(Scorch.overhang(sight, onTop, whole, true, Set.of(), 0, true) > 0.0F);
        assertTrue(Scorch.overhang(sight, onTop, whole, true, Set.of(), 0, false) < 0.0F);
        assertEquals(0.0F, Scorch.overhang(sight, onTop, whole, true, Set.of(), 1, false));
    }

    @Test
    void boundsCoverOuterStreaksAtMaxPower() {
        Vec3 center = new Vec3(0.5, 64.0, 0.5);
        for (float radius : new float[] {4.0F, 16.0F, 32.0F}) {
            float reach = Scorch.reach(radius);
            AABB bounds = Scorch.boundsFor(center, reach);
            double tip = reach * 1.1 + 0.9;
            assertTrue(bounds.contains(center.x + tip, center.y, center.z), "positive X streak at " + radius);
            assertTrue(bounds.contains(center.x - tip, center.y, center.z), "negative X streak at " + radius);
            assertTrue(bounds.contains(center.x, center.y + tip, center.z), "positive Y streak at " + radius);
        }
    }

    @Test
    void sameTickSurgeDoesNotDoubleCountRadius() {
        Vec3 center = new Vec3(0.5, 64.0, 0.5);
        // Same-tick stack of 27 TNT: Chain.surge marks radius 12, then BlastEffects.start arrives with alreadyCounted = true.
        Scorch.addMark(center, 12.0F, BlastProfile.USUAL, 0x808080, true);
        Scorch.addMark(center, 12.0F, BlastProfile.USUAL, 0x808080, true);
        assertEquals(1, Scorch.patchCount());
        assertEquals(12.0F, Scorch.patchRadius(0), 1.0E-4F);

        // Multi-tick chain hitting 27 TNT: 26 accumulated, then surge + 27th TNT on the surge tick.
        Scorch.clear();
        for (int i = 0; i < 26; i++) {
            Scorch.addMark(center, 4.0F, BlastProfile.USUAL, 0x808080, false);
        }
        Scorch.addMark(center, 12.0F, BlastProfile.USUAL, 0x808080, true);
        Scorch.addMark(center, 4.0F, BlastProfile.USUAL, 0x808080, true);
        assertEquals(1, Scorch.patchCount());
        assertEquals(12.0F, Scorch.patchRadius(0), 1.0E-3F);
    }

    @Test
    void growingChainAbsorbsOverlappingPatches() {
        // Two TNT 8 blocks apart exceed mergeReach(4, 4) = 6.72, so they start separate.
        Scorch.addMark(new Vec3(0.5, 64.0, 0.5), 4.0F, BlastProfile.USUAL, 0x808080, false);
        Scorch.addMark(new Vec3(8.5, 64.0, 0.5), 4.0F, BlastProfile.USUAL, 0x808080, false);
        assertEquals(2, Scorch.patchCount());

        // A third TNT in between grows the first patch until it overlaps the second, absorbing it cleanly.
        Scorch.addMark(new Vec3(4.5, 64.0, 0.5), 4.0F, BlastProfile.USUAL, 0x808080, false);
        assertEquals(1, Scorch.patchCount());
        assertEquals((float) Math.cbrt(3.0 * 64.0), Scorch.patchRadius(0), 1.0E-3F);
        assertEquals(3, Scorch.patchSpotCount(0));
        assertTrue(Scorch.patchBounds(0).contains(0.5, 64.0, 0.5));
        assertTrue(Scorch.patchBounds(0).contains(8.5, 64.0, 0.5));
    }

    @Test
    void evictionProtectsFreshMajorCraterFromStrayTnt() {
        // Fresh major crater at the origin, aged slightly while stray TNT keep landing outside mergeReach.
        Scorch.addMark(new Vec3(0.5, 64.0, 0.5), 24.0F, BlastProfile.USUAL, 0x808080, false);
        Scorch.agePatchForTest(0, 40.0F, true);
        for (int i = 1; i <= 30; i++) {
            Scorch.addMark(new Vec3(i * 40.0, 64.0, 0.5), 4.0F, BlastProfile.USUAL, 0x808080, false);
        }
        assertEquals(24, Scorch.patchCount());
        boolean majorSurvived = false;
        for (int i = 0; i < Scorch.patchCount(); i++) {
            majorSurvived |= Scorch.patchRadius(i) >= 24.0F;
        }
        assertTrue(majorSurvived, "fresh major crater should not be evicted by stray TNT");

        // Equal-sized marks still evict oldest first, and a nearly faded major crater yields to fresh blasts.
        assertTrue(Scorch.evictionScore(100.0F, 900.0F, 4.0F) > Scorch.evictionScore(10.0F, 900.0F, 4.0F));
        assertTrue(Scorch.evictionScore(1350.0F, 1500.0F, 24.0F) > Scorch.evictionScore(0.0F, 900.0F, 4.0F));
    }

    @Test
    void sameTickBlockUpdatesBakeImmediatelyAndBakedChainsDebounce() {
        Vec3 center = new Vec3(0.5, 64.0, 0.5);
        // Crater block update arrives earlier in the same tick before Scorch.addMark runs.
        Scorch.blockChanged(new BlockPos(0, 63, 0));
        Scorch.addMark(center, 4.0F, BlastProfile.USUAL, 0x808080, false);
        assertEquals(1, Scorch.patchBakeWait(0));

        // Once already baked, absorbing more blasts from a chain debounces instead of thrashing every 3 ticks.
        Scorch.agePatchForTest(0, 5.0F, true);
        Scorch.addMark(center.add(2.0, 0.0, 0.0), 4.0F, BlastProfile.USUAL, 0x808080, false);
        assertTrue(Scorch.patchBakeWait(0) > 3, "expected debounced rebake delay, got " + Scorch.patchBakeWait(0));
    }

    @Test
    void chainSubBlastsSeeAcrossRidgesAndRecoverFromBuriedCentroid() {
        // Two sub-craters split by a full-height ridge along x = 0.
        ScorchSight ridge = field();
        for (int z = -12; z <= 12; z++) {
            for (int y = 64; y <= 72; y++) {
                ridge.wholeBlock(0, y, z);
            }
        }
        Vec3 west = new Vec3(-4.5, 64.06, 0.5);
        Vec3 east = new Vec3(4.5, 64.06, 0.5);
        ridge.fireball(new Vec3(0.5, 64.06, 0.5), 8.0F, List.of(west, east));
        assertEquals(1.0F, ridge.spotExposure(0, -3.5, 64.06, 0.5));
        assertEquals(0.0F, ridge.spotExposure(0, 3.5, 64.06, 0.5));
        assertEquals(1.0F, ridge.spotExposure(1, 3.5, 64.06, 0.5));
        assertEquals(0.0F, ridge.spotExposure(1, -3.5, 64.06, 0.5));

        // Centroid buried inside solid rock with a cave opening to the east: escapes sideways instead of going dark.
        ScorchSight cave = new ScorchSight(-6, 60, -6, 6, 72, 6);
        for (int x = -6; x <= 6; x++) {
            for (int y = 60; y <= 72; y++) {
                for (int z = -6; z <= 6; z++) {
                    if (!(x >= 2 && y >= 63 && y <= 66 && Math.abs(z) <= 2)) {
                        cave.wholeBlock(x, y, z);
                    }
                }
            }
        }
        cave.fireball(new Vec3(0.5, 64.5, 0.5), 4.0F);
        assertTrue(cave.exposure(4.5, 64.5, 0.5) > 0.0F, "buried centroid should escape sideways into the open cave");
    }

    @Test
    void mipmapHalvingPreservesThinEmberVeinsAndHottestPhase() {
        byte[] twoByTwo = new byte[2 * 2 * 4];
        // One hot ember pixel (soot=200, heat=200, phase=77, shade=160); the other three are cool soot=0, heat=0.
        twoByTwo[0] = (byte) 200;
        twoByTwo[1] = (byte) 200;
        twoByTwo[2] = (byte) 77;
        twoByTwo[3] = (byte) 160;
        byte[] half = ScorchRenderer.Tiles.halved(twoByTwo, 1);
        assertEquals(50, half[0] & 0xFF, "soot should box-average");
        assertTrue((half[1] & 0xFF) > 100, "thin ember vein should survive mip halving: " + (half[1] & 0xFF));
        assertEquals(77, half[2] & 0xFF, "phase should follow the hottest pixel");
        assertEquals(40, half[3] & 0xFF, "shade should box-average");

        // Cold pixels stay completely cold.
        byte[] cold = new byte[2 * 2 * 4];
        assertEquals(0, ScorchRenderer.Tiles.halved(cold, 1)[1] & 0xFF);
    }

    @Test
    void hotterHeatSurvivesMerge() {
        Heat bed = Heat.of(1.6F, 1.35F, 1.7F);
        Heat creeper = Heat.of(0.75F, 0.9F, 0.5F);
        assertEquals(bed, Heat.hotter(bed, creeper));
        assertEquals(bed, Heat.hotter(creeper, bed));
    }

    @Test
    void multiSpotFaceEvaluationScorchesBothSidesOfRidgeAndKeepsOuterWallBackClean() {
        // Two sub-blasts separated by a ridge at x = 0, plus an outer wall at x = 8.
        ScorchSight sight = field();
        for (int z = -12; z <= 12; z++) {
            for (int y = 64; y <= 72; y++) {
                sight.wholeBlock(0, y, z);
                sight.wholeBlock(8, y, z);
            }
        }
        Vec3 west = new Vec3(-4.5, 64.06, 0.5);
        Vec3 east = new Vec3(4.5, 64.06, 0.5);
        Vec3 centroid = new Vec3(0.5, 64.06, 0.5);
        float spotReach = Scorch.reach(4.0F);
        float mergedRadius = (float) Math.cbrt(2.0 * 64.0);
        Scorch.Blast blast = new Scorch.Blast(centroid, mergedRadius, Scorch.reach(mergedRadius), 42,
            List.of(new Scorch.Spot(west, spotReach), new Scorch.Spot(east, spotReach)), 64.06);
        sight.fireball(centroid, mergedRadius, List.of(west, east));

        AABB whole = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
        // Both sides of the dividing ridge face their respective sub-blast and scorch cleanly.
        assertTrue(Scorch.evaluateFace(sight, blast, new BlockPos(0, 64, 0), null, whole, true, Direction.WEST, true, Set.of(), 4) != null);
        assertTrue(Scorch.evaluateFace(sight, blast, new BlockPos(0, 64, 0), null, whole, true, Direction.EAST, true, Set.of(), 4) != null);
        // Ground inside both sub-craters scorches cleanly despite the ridge between them.
        assertTrue(Scorch.evaluateFace(sight, blast, new BlockPos(-4, 63, 0), null, whole, true, Direction.UP, true, Set.of(), 4) != null);
        assertTrue(Scorch.evaluateFace(sight, blast, new BlockPos(4, 63, 0), null, whole, true, Direction.UP, true, Set.of(), 4) != null);
        // The back of the outer wall at x = 8 faces away from every sub-blast and stays completely clean.
        assertEquals(null, Scorch.evaluateFace(sight, blast, new BlockPos(8, 64, 0), null, whole, true, Direction.EAST, true, Set.of(), 4));
        assertEquals(null, Scorch.evaluateFace(sight, blast, new BlockPos(10, 63, 0), null, whole, true, Direction.UP, true, Set.of(), 4));
    }
}
