package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.explosionsreimagined.blast.Heat;
import com.github.poitchin.explosionsreimagined.blast.HotGround;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class ScorchTest {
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
}
