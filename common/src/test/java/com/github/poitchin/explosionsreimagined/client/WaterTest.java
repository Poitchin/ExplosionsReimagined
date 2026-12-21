package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** How wet a blast is, and what reaches the surface. */
class WaterTest {
    @Test
    void wetByWhereTheSurfaceIsInTheFireball() {
        assertEquals(0.5F, Water.under(64.0, 64.0, 4.0F), 1.0E-6F);
        assertEquals(1.0F, Water.under(66.0, 64.0, 4.0F), 1.0E-6F);
        assertEquals(1.0F, Water.under(80.0, 64.0, 4.0F), 1.0E-6F);
        assertEquals(0.0F, Water.under(62.0, 64.0, 4.0F), 1.0E-6F);
        // A bigger blast is only partly under the same water.
        assertTrue(Water.under(65.0, 64.0, 10.0F) < Water.under(65.0, 64.0, 4.0F));
    }

    @Test
    void dryAndWetAddUp() {
        assertEquals(1.0F, Water.dry(null));
        assertEquals(0.0F, Water.wet(null));
        Water half = new Water(0.4F, 70.0, 2.0F, 1.0F, false, 0x3F76E4);
        assertEquals(1.0F, Water.dry(half) + Water.wet(half), 1.0E-6F);
    }

    @Test
    void deeperBreaksTheSurfaceLess() {
        float last = 2.0F;
        for (float depth = 0.0F; depth <= 12.0F; depth += 1.0F) {
            float here = Surface.power(1.0F, 1.0F, depth, 4.0F);
            assertTrue(here < last, "at " + depth);
            last = here;
        }
        assertEquals(0.0F, Surface.power(1.0F, 1.0F, 12.0F, 4.0F), 1.0E-6F);
        // A puddle or a narrow shaft has little to throw.
        assertEquals(0.0F, Surface.power(1.0F, 0.0F, 1.0F, 4.0F), 1.0E-6F);
        assertTrue(Surface.power(1.0F, 0.3F, 1.0F, 4.0F) < Surface.power(1.0F, 1.0F, 1.0F, 4.0F));
    }

    @Test
    void theDeeperTheLater() {
        assertTrue(Surface.plumeDelay(8.0F) > Surface.plumeDelay(1.0F));
        assertTrue(Surface.boilDelay(20.0F) > Surface.boilDelay(10.0F));
        assertTrue(Surface.boilDelay(10.0F) > Surface.plumeDelay(10.0F));
    }

    @Test
    void shallowPlumePeaksBelowSurfaceAndFlightScalesWithHeight() {
        double waterline = Surface.plumeHeight(4.0F, 0.0F, 0.8F);
        double shallow = Surface.plumeHeight(4.0F, 2.4F, 0.8F);
        assertTrue(shallow > waterline);
        assertTrue(Surface.flightTicks(shallow) > Surface.flightTicks(waterline));
    }

    @Test
    void onlyDeepChurnPulses() {
        assertEquals(1.0F, ChurnParticle.pulse(7.5F, 0.0F), 1.0E-6F);
        assertTrue(ChurnParticle.pulse(7.5F, 1.0F) < 1.0F);
        assertEquals(1.0F, ChurnParticle.pulse(1.0F, 1.0F), 1.0E-6F);
        assertEquals(1.0F, ChurnParticle.pulse(15.0F, 1.0F), 1.0E-6F);
    }

    @Test
    void hugeSubmergedBlastsStayFullyUnderwaterAndBounded() {
        // Four blocks under in real water fully smothers even power-24 and power-48 blasts.
        assertEquals(1.0F, Water.under(68.0, 64.0, 24.0F), 1.0E-6F);
        assertEquals(1.0F, Water.under(68.0, 64.0, 48.0F), 1.0E-6F);
        // Plume height and column fallback timing scale with size and stay capped at MAX_SIZE.
        assertEquals(64.0, Surface.plumeHeight(48.0F, 24.0F, 1.0F), 1.0E-6);
        assertTrue(Surface.landTicks(46.0) > Surface.landTicks(10.0));
        assertTrue(Surface.landTicks(46.0) < Surface.flightTicks(46.0) * 0.65);
        assertTrue(WaterColumn.fallTicks(24.0F) > WaterColumn.fallTicks(12.0F));
        assertEquals(WaterColumn.fallTicks(48.0F), WaterColumn.fallTicks(96.0F));
    }
}
