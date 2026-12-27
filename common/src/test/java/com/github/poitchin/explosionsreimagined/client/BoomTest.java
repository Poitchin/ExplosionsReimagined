package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class BoomTest {
    private static Boom tnt(double x) {
        return new Boom(new Vec3(x, 64.0, 0.0), 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, null);
    }

    @Test
    void oneBlastIsLeftAlone() {
        assertEquals(List.of(tnt(0.0)), Boom.merge(List.of(tnt(0.0))));
    }

    @Test
    void neighboursJoinByVolume() {
        List<Boom> together = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            together.add(tnt(i * 0.5));
        }
        List<Boom> merged = Boom.merge(together);
        assertEquals(1, merged.size());
        assertEquals(8.0F, merged.getFirst().radius(), 1.0E-4F);
        assertEquals(1.75, merged.getFirst().center().x, 1.0E-6);
    }

    @Test
    void distantBlastsStayApart() {
        assertEquals(2, Boom.merge(List.of(tnt(0.0), tnt(40.0))).size());
    }

    @Test
    void hundredsTogetherStayDrawable() {
        List<Boom> field = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            field.add(tnt(i % 5));
        }
        List<Boom> merged = Boom.merge(field);
        assertEquals(1, merged.size());
        assertEquals(Boom.MAX_RADIUS, merged.getFirst().radius());
    }

    @Test
    void waterIsKeptWhenJoined() {
        Water lake = new Water(1.0F, 70.0, 6.0F, 1.0F, false, 0x3F76E4);
        Boom dry = new Boom(Vec3.ZERO, 6.0F, false, BlastProfile.USUAL, null, Double.NaN, null, null);
        Boom wet = new Boom(new Vec3(1.0, 0.0, 0.0), 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, lake);
        assertEquals(lake, Boom.merge(List.of(wet)).getFirst().water());
        assertEquals(lake, wet.withProfile(BlastProfile.USUAL, true).water());
        // Dry or shallow and submerged blasts stay separate so Boom.merge agrees with Chain.joins.
        assertEquals(2, Boom.merge(List.of(dry, wet)).size());
        Water puddle = new Water(0.2F, 64.0, 0.0F, 0.4F, false, 0x3F76E4);
        Boom shallow = new Boom(Vec3.ZERO, 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, puddle);
        assertEquals(2, Boom.merge(List.of(shallow, wet)).size());
        assertEquals(puddle, Boom.merge(List.of(dry, shallow)).getFirst().water());
    }

    @Test
    void silentOnlyIfAllAre() {
        Boom quiet = new Boom(Vec3.ZERO, 4.0F, true, BlastProfile.USUAL, null, Double.NaN, null, null);
        assertTrue(Boom.merge(List.of(quiet, quiet)).getFirst().silent());
        assertTrue(!Boom.merge(List.of(quiet, new Boom(Vec3.ZERO, 4.0F, false, BlastProfile.USUAL, null, Double.NaN, null, null))).getFirst().silent());
    }
}
