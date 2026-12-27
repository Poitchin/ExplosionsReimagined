package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.explosionsreimagined.BlastServer;
import org.junit.jupiter.api.Test;

/** How shake and sound change with distance. */
class FeelTest {
    @Test
    void shakeFadesWithDistanceAndStops() {
        float last = 2.0F;
        for (int blocks = 0; blocks <= 60; blocks += 5) {
            float here = CameraShake.strength(4.0F, blocks);
            assertTrue(here < last, "at " + blocks);
            last = here;
        }
        assertEquals(0.0F, CameraShake.strength(4.0F, 64.0));
        assertTrue(CameraShake.strength(6.0F, 20.0) > CameraShake.strength(3.0F, 20.0));
        assertTrue(CameraShake.strength(100.0F, 0.0) <= 1.0F);
    }

    @Test
    void soundArrivesLater() {
        assertEquals(0, BoomAudio.delayTicks(2.0));
        assertEquals(10, BoomAudio.delayTicks(100.0));
    }

    @Test
    void crackNearRumbleFar() {
        BoomAudio.Mix near = dryMix(0.0, false);
        assertEquals(1.0F, near.crack());
        assertEquals(0.0F, near.rumble());
        BoomAudio.Mix far = dryMix(0.7, false);
        assertEquals(0.0F, far.crack());
        assertTrue(far.rumble() > far.body());
        assertTrue(far.pitch() < near.pitch());
    }

    @Test
    void nothingIsSilentInTheMiddleAndAllIsAtTheEdge() {
        for (double d = 0.0; d < 0.85; d += 0.05) {
            BoomAudio.Mix mix = dryMix(d, false);
            assertTrue(mix.crack() + mix.body() + mix.rumble() > 0.05F, "at " + d);
        }
        BoomAudio.Mix edge = dryMix(1.0, false);
        assertEquals(0.0F, edge.crack() + edge.body() + edge.thump() + edge.rumble(), 1.0E-6F);
    }

    @Test
    void wallsTakeTheCrack() {
        assertTrue(dryMix(0.1, true).crack() < dryMix(0.1, false).crack() * 0.5F);
    }

    @Test
    void throughTheSurfaceOnlyTheThumpGetsAcross() {
        BoomAudio.Mix dry = dryMix(0.1, false);
        BoomAudio.Mix fromWater = BoomAudio.Mix.at(0.1, false, 1.0F, false);
        assertTrue(fromWater.crack() < dry.crack() * 0.2F);
        assertTrue(fromWater.body() < dry.body());
        assertEquals(dry.thump(), fromWater.thump(), 1.0E-6F);
        assertTrue(fromWater.pitch() < dry.pitch());
    }

    @Test
    void anEarInTheWaterHearsLittleFromTheAir() {
        BoomAudio.Mix dry = dryMix(0.1, false);
        BoomAudio.Mix fromAir = BoomAudio.Mix.at(0.1, false, 0.0F, true);
        assertEquals(0.0F, fromAir.crack());
        assertTrue(fromAir.body() < dry.body() && fromAir.thump() < dry.thump());
        // But from the water it is all body and thump.
        BoomAudio.Mix fromWater = BoomAudio.Mix.at(0.1, false, 1.0F, true);
        assertTrue(fromWater.thump() >= dry.thump());
        assertTrue(fromWater.body() > fromAir.body());
    }

    @Test
    void halfWetIsBetween() {
        float dry = dryMix(0.1, false).crack();
        float wet = BoomAudio.Mix.at(0.1, false, 1.0F, false).crack();
        float half = BoomAudio.Mix.at(0.1, false, 0.5F, false).crack();
        assertTrue(half < dry && half > wet);
    }

    @Test
    void waterCarriesTheJolt() {
        assertEquals(1.0F, BoomAudio.waterShake(0.0F, false));
        assertTrue(BoomAudio.waterShake(1.0F, true) > 1.0F);
        assertTrue(BoomAudio.waterShake(1.0F, false) < 1.0F);
        assertTrue(BoomAudio.waterShake(0.0F, true) < 1.0F);
        assertTrue(BoomAudio.waterReach(1.0F, true) > BoomAudio.waterReach(1.0F, false));
    }

    @Test
    void rangeAndShakeDurationScaleUpForHighPowerBlasts() {
        // TNT and charged creeper stay at their baseline ranges.
        assertEquals(288.0, BlastServer.range(4.0F), 1.0E-6);
        assertEquals(384.0, BlastServer.range(6.0F), 1.0E-6);
        // High-power blasts keep growing monotonically up to the 720-block cap.
        assertTrue(BlastServer.range(16.0F) > BlastServer.range(12.0F));
        assertTrue(BlastServer.range(32.0F) > BlastServer.range(16.0F));
        assertTrue(BlastServer.range(48.0F) > BlastServer.range(32.0F));
        assertEquals(720.0, BlastServer.range(96.0F), 1.0E-6);

        // Flying blocks are drawn, and sent, from 96 blocks away for TNT and up to 256 for huge blasts.
        assertEquals(96.0, BlastServer.debrisRange(4.0F), 1.0E-6);
        assertTrue(BlastServer.debrisRange(16.0F) > 128.0);
        assertEquals(256.0, BlastServer.debrisRange(32.0F), 1.0E-6);

        // Camera shake decay slows down for high-power blasts so they rumble longer.
        assertEquals(CameraShake.decayFor(4.0F), CameraShake.decayFor(6.0F), 1.0E-6F);
        assertTrue(CameraShake.decayFor(16.0F) < CameraShake.decayFor(4.0F));
        assertTrue(CameraShake.decayFor(32.0F) < CameraShake.decayFor(16.0F));
        assertTrue(CameraShake.decayFor(48.0F) >= 0.015F);
    }

    /** A blast in the open air, heard in it. */
    private static BoomAudio.Mix dryMix(double heard, boolean muffled) {
        return BoomAudio.Mix.at(heard, muffled, 0.0F, false);
    }
}
