package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Ground-dust wave reach, falloff, surface looseness, and airborne dust tinting. */
class GroundDustTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void waveFrontExpandsMonotonicallyToReach() {
        float reach = GroundDust.reach(4.0F, 1.0F);
        assertEquals(16.0F, reach, 1.0E-5F);
        float last = -1.0F;
        for (int age = 0; age <= GroundDust.TICKS; age++) {
            float now = GroundDust.radiusAt(reach, age, GroundDust.TICKS);
            assertTrue(now > last, "age " + age);
            last = now;
        }
        assertEquals(reach, last, 1.0E-5F);
        // Huge chain surges cap their scan reach so they stay bounded.
        assertEquals(120.0F, GroundDust.reach(50.0F, 1.5F), 1.0E-5F);
    }

    @Test
    void aSurgeTakesAPlaceOnlyIfItRaisesDust() {
        GroundDust.clear();
        Boom grounded = new Boom(new Vec3(0.0, 64.0, 0.0), 4.0F, false, BlastProfile.USUAL, new Ground(63.0, 0x8A7460), 63.0, null, null);
        Boom airborne = new Boom(new Vec3(0.0, 90.0, 0.0), 14.0F, false, BlastProfile.USUAL, new Ground(63.0, 0x8A7460), 63.0, null, null);
        for (int i = 0; i < 6; i++) {
            GroundDust.add(grounded, 1.0F);
        }
        int full = GroundDust.count();
        GroundDust.surge(airborne, 1.0F);
        int after = GroundDust.count();
        GroundDust.surge(grounded, 1.0F);
        int last = GroundDust.count();
        GroundDust.clear();
        assertEquals(4, full);
        assertEquals(full, after);
        assertEquals(full, last);
    }

    @Test
    void largerBlastWavesRollOutLonger() {
        assertEquals(GroundDust.TICKS, GroundDust.duration(22.0F));
        assertTrue(GroundDust.duration(70.0F) > GroundDust.TICKS);
        assertTrue(GroundDust.duration(105.0F) > GroundDust.duration(70.0F));
        assertEquals(36, GroundDust.duration(400.0F));
    }

    @Test
    void falloffWeakensWithDistance() {
        assertEquals(1.0F, GroundDust.falloff(0.0F, 22.0F), 1.0E-6F);
        assertEquals(0.0F, GroundDust.falloff(22.0F, 22.0F), 1.0E-6F);
        assertEquals(0.0F, GroundDust.falloff(30.0F, 22.0F), 1.0E-6F);
        assertTrue(GroundDust.falloff(6.0F, 22.0F) > GroundDust.falloff(12.0F, 22.0F));
        assertTrue(GroundDust.falloff(12.0F, 22.0F) > GroundDust.falloff(18.0F, 22.0F));
    }

    @Test
    void looseGroundThrowsMoreDustThanHardOrSlickGround() {
        float sand = GroundDust.looseness(Blocks.SAND.defaultBlockState());
        float snow = GroundDust.looseness(Blocks.SNOW_BLOCK.defaultBlockState());
        float grass = GroundDust.looseness(Blocks.GRASS_BLOCK.defaultBlockState());
        float stone = GroundDust.looseness(Blocks.STONE.defaultBlockState());
        float ice = GroundDust.looseness(Blocks.ICE.defaultBlockState());
        float glass = GroundDust.looseness(Blocks.GLASS.defaultBlockState());

        assertTrue(sand > grass);
        assertTrue(snow > grass);
        assertTrue(grass > stone);
        assertTrue(stone > 0.0F);
        assertEquals(0.0F, ice);
        assertEquals(0.0F, glass);
    }

    @Test
    void dustColorRespectsSnowGrassAndSand() {
        int snow = GroundDust.dustColor(0xFFFFFF, false, true);
        assertTrue((snow >> 16 & 0xFF) > 235 && (snow >> 8 & 0xFF) > 240 && (snow & 0xFF) > 245);

        int grass = GroundDust.dustColor(0x7FB238, true, false);
        // Green grass should pull toward warm brown earth, not stay bright green.
        assertTrue((grass >> 16 & 0xFF) > (grass >> 8 & 0xFF) - 10);

        int redSand = GroundDust.dustColor(0xD87F33, false, false);
        // Red sand keeps its warm orange-red character.
        assertTrue((redSand >> 16 & 0xFF) > (redSand & 0xFF) + 60);
    }

    @Test
    void subTickPreAdvanceInterpolatesContinuouslyAcrossSweepBand() {
        assertEquals(1.0F, GroundDust.subTick(20.0, 20.0F, 26.0F), 1.0E-6F);
        assertEquals(0.5F, GroundDust.subTick(23.0, 20.0F, 26.0F), 1.0E-6F);
        assertEquals(0.0F, GroundDust.subTick(26.0, 20.0F, 26.0F), 1.0E-6F);
    }

    @Test
    void launchedDustFrameStaysContinuousAcrossTickBoundary() {
        for (int minFrame : new int[] {1, 2, 3}) {
            // Freshly launched puff at the outer edge (age = 1 after launch, elapsed = 0) starts at minFrame.
            assertEquals(minFrame, GroundDust.dustFrame(1, 0.0F, 15, minFrame));
            // A puff launched on the next tick at the shared boundary (age = 1, elapsed = 1) matches the prior tick's outer puff (age = 2, elapsed = 0).
            assertEquals(GroundDust.dustFrame(2, 0.0F, 15, minFrame), GroundDust.dustFrame(1, 1.0F, 15, minFrame));
            assertEquals(Sprites.FRAMES - 1, GroundDust.dustFrame(15, 0.9F, 15, minFrame));
        }
    }
}
