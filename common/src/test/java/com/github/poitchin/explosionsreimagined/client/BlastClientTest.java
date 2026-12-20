package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
