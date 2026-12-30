package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertEquals(0.0F, BlastEffects.pulse(1.0F, 4.0F), 1.0E-6F);
        assertEquals(1.0F, BlastEffects.pulse(8.0F, 4.0F), 1.0E-6F);
        assertEquals(1.0F, ChurnParticle.pulse(ChurnParticle.CLOSED, 0.0F, ChurnParticle.MOST), 1.0E-6F);
        assertEquals(1.0F, ChurnParticle.pulse(1.0F, 1.0F, ChurnParticle.MOST), 1.0E-6F);
        // In on itself, then out again, but not as far.
        float closed = ChurnParticle.pulse(ChurnParticle.CLOSED, 1.0F, ChurnParticle.MOST);
        float again = ChurnParticle.pulse(40.0F, 1.0F, ChurnParticle.MOST);
        assertTrue(closed < 0.5F);
        assertTrue(closed < again && again < 1.0F);
        assertTrue(closed < ChurnParticle.pulse(ChurnParticle.CLOSED, 0.5F, ChurnParticle.MOST));
    }

    @Test
    void theWaterSwellsButOnlySoFar() {
        float last = Float.MAX_VALUE;
        for (float depth = 3.0F; depth <= 11.0F; depth += 1.0F) {
            float here = Swell.height(4.0F, depth, Surface.power(1.0F, 1.0F, depth, 4.0F));
            assertTrue(here > 0.0F && here < last, "at " + depth);
            last = here;
        }
        // It can't lift more water than there is over the blast.
        assertEquals(0.0F, Swell.height(4.0F, 0.0F, 1.0F), 1.0E-6F);
        assertEquals(0.5F, Swell.height(4.0F, 0.5F, 1.0F), 1.0E-6F);
        assertTrue(Swell.height(8.0F, 4.0F, 0.8F) > Swell.height(4.0F, 4.0F, 0.8F));
        assertEquals(Swell.MAX_HEIGHT, Swell.height(48.0F, 10.0F, 1.5F), 1.0E-6F);
        assertEquals(Swell.MAX_REACH, Swell.reach(48.0F, 1.5F), 1.0E-6F);
    }

    @Test
    void theSwellRisesAndSinksBack() {
        assertEquals(0.0F, Swell.lift(0.0F, 5), 1.0E-6F);
        assertEquals(1.0F, Swell.lift(5.0F, 5), 1.0E-6F);
        assertTrue(Swell.lift(2.0F, 5) < Swell.lift(4.0F, 5));
        assertTrue(Swell.lift(7.0F, 5) > Swell.lift(10.0F, 5));
        assertEquals(0.0F, Swell.lift(60.0F, 5), 1.0E-6F);
    }

    @Test
    void theSwellRollsOutAsARing() {
        float reach = 3.2F;
        int rise = 5;
        assertEquals(1.0F, Swell.shape(0.0F, rise, rise, reach), 1.0E-6F);
        float lastAt = 0.0F;
        float lastHigh = 1.0F;
        for (int age = rise + 11; age < Swell.life(reach, rise); age += 4) {
            float at = 0.0F;
            float high = 0.0F;
            for (float away = 0.0F; away < 20.0F; away += 0.1F) {
                float here = Swell.shape(away, age, rise, reach);
                if (here > high) {
                    high = here;
                    at = away;
                }
            }
            assertTrue(at > lastAt && high < lastHigh, "at " + age);
            lastAt = at;
            lastHigh = high;
        }
        assertTrue(lastAt > reach * 2.0F);
        for (float away = 0.0F; away < 20.0F; away += 0.5F) {
            assertEquals(0.0F, Swell.shape(away, Swell.life(reach, rise), rise, reach), 1.0E-3F);
        }
        assertEquals(Swell.MAX_SPREAD, Swell.spread(Swell.MAX_REACH), 1.0E-6F);
    }

    @Test
    void noWaterMovesPastWhereTheSwellIsDrawn() {
        for (float reach : new float[] {1.0F, 2.5F, 4.0F, 6.0F, Swell.MAX_REACH}) {
            for (int age = 0; age <= Swell.life(reach, 5); age++) {
                assertEquals(0.0F, Swell.shape(Swell.out(reach), age, 5, reach), 1.0E-6F, "reach " + reach + " at " + age);
            }
        }
    }

    @Test
    void theSwellStaysInItsOwnWater() {
        // A wall with water on both sides, then the same with a gap in it.
        boolean[] wet = new boolean[25];
        for (int i = 0; i < wet.length; i++) {
            wet[i] = i % 5 != 3;
        }
        boolean[] joined = Swell.joined(wet, 5, 12);
        assertTrue(joined[10] && joined[2] && joined[22]);
        assertFalse(joined[13] || joined[14] || joined[4]);
        wet[3] = true;
        assertTrue(Swell.joined(wet, 5, 12)[24]);
        assertFalse(Swell.joined(wet, 5, -1)[12]);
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
