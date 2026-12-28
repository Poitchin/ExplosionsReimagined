package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The light a flash adds. */
class FlashTest {
    @Test
    void dimColoursAddTheSameLightButNeverLookDim() {
        for (int color : new int[] {0xFFE09E, 0x384444, 0x546967, 0x101010, 0x000040}) {
            Flash.Light light = Flash.Light.of(color, 0.8F);
            assertEquals((color >> 16 & 0xFF) / 255.0F * 0.8F, light.red() * light.strength(), 1.0E-5F);
            assertEquals((color >> 8 & 0xFF) / 255.0F * 0.8F, light.green() * light.strength(), 1.0E-5F);
            assertEquals((color & 0xFF) / 255.0F * 0.8F, light.blue() * light.strength(), 1.0E-5F);
            assertTrue(light.strength() <= 0.8F);
            // What Complementary takes for a lightning bolt.
            assertTrue(light.red() >= 0.45F || light.green() >= 0.45F || light.blue() >= 0.5F);
        }
    }

    @Test
    void blackAddsNothing() {
        assertEquals(0.0F, Flash.Light.of(0, 1.0F).red());
    }
}
