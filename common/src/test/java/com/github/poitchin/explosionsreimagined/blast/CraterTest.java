package com.github.poitchin.explosionsreimagined.blast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Craters against a copy of vanilla's own way of picking blocks, on made-up ground. */
class CraterTest {
    private static final float TNT = 4.0F;
    private static final float DIRT = 0.5F;
    private static final float STONE = 6.0F;
    private static final Vec3 ON_GROUND = new Vec3(0.5, 0.0625, 0.5);
    private static final Crater.Terrain FIELD = terrain(p -> p.getY() < 0 ? DIRT : Crater.NOTHING);
    private static final Crater.Terrain ROCK = terrain(p -> p.getY() < 0 ? STONE : Crater.NOTHING);
    private static final Crater.Terrain SOIL_ON_ROCK = terrain(p -> p.getY() >= 0 ? Crater.NOTHING : p.getY() >= -2 ? DIRT : STONE);
    private static final Crater.Terrain TUNNEL = terrain(p -> inTunnel(p) ? Crater.NOTHING : DIRT);
    private static final Crater.Terrain BURIED = terrain(p -> DIRT);

    private static Crater.Terrain terrain(ToDoubleFunction<BlockPos> resistance) {
        return new Crater.Terrain() {
            @Override
            public float resistance(BlockPos pos) {
                return (float) resistance.applyAsDouble(pos);
            }

            @Override
            public boolean breakable(BlockPos pos, float power) {
                return resistance.applyAsDouble(pos) >= 0.0;
            }
        };
    }

    private static boolean inTunnel(BlockPos pos) {
        return pos.getY() >= 0 && pos.getY() < 3 && Math.abs(pos.getZ()) <= 1;
    }

    /** What {@code ServerExplosion.calculateExplodedPositions} would break. */
    private static Set<BlockPos> vanilla(Vec3 center, float radius, Crater.Terrain terrain, long seed) {
        RandomSource random = RandomSource.create(seed);
        Set<BlockPos> broken = new HashSet<>();
        for (Vec3 ray : Rays.ALL) {
            float left = radius * (0.7F + random.nextFloat() * 0.6F);
            for (Vec3 at = center; left > 0.0F; at = at.add(ray.scale(0.3F))) {
                BlockPos pos = BlockPos.containing(at);
                float resistance = terrain.resistance(pos);
                if (resistance >= 0.0F) {
                    left -= (resistance + 0.3F) * 0.3F;
                    if (left > 0.0F) {
                        broken.add(pos);
                    }
                }
                left -= 0.22500001F;
            }
        }
        return broken;
    }

    private static int layer(List<BlockPos> crater, int y) {
        return (int) crater.stream().filter(p -> p.getY() == y).count();
    }

    @Test
    void breaksAsManyBlocksAsVanilla() {
        Map<String, Crater.Terrain> grounds = Map.of("field", FIELD, "rock", ROCK, "soil", SOIL_ON_ROCK, "tunnel", TUNNEL, "buried", BURIED);
        grounds.forEach((name, terrain) -> {
            for (float radius : new float[] {3.0F, TNT, 6.0F}) {
                for (long seed = 0; seed < 5; seed++) {
                    int count = vanilla(ON_GROUND, radius, terrain, seed).size();
                    List<BlockPos> crater = Crater.pick(ON_GROUND, radius, count, terrain);
                    assertEquals(count, crater.size(), name + " " + radius);
                    assertEquals(count, new HashSet<>(crater).size(), name + " " + radius + " twice the same block");
                }
            }
        });
    }

    @Test
    void cratersAreBowls() {
        List<BlockPos> crater = Crater.pick(ON_GROUND, TNT, vanilla(ON_GROUND, TNT, FIELD, 1L).size(), FIELD);
        assertTrue(layer(crater, -1) > layer(crater, -2) && layer(crater, -2) > layer(crater, -3) && layer(crater, -3) > 0, crater.toString());
        Set<BlockPos> dug = new HashSet<>(crater);
        for (BlockPos pos : crater) {
            assertTrue(pos.getY() == -1 || dug.contains(pos.above()), "overhang at " + pos);
        }
    }

    @Test
    void runsAlongTunnels() {
        Set<BlockPos> vanilla = vanilla(ON_GROUND, TNT, TUNNEL, 1L);
        List<BlockPos> crater = Crater.pick(ON_GROUND, TNT, vanilla.size(), TUNNEL);
        int before = vanilla.stream().mapToInt(p -> Math.abs(p.getX())).max().orElseThrow();
        int after = crater.stream().mapToInt(p -> Math.abs(p.getX())).max().orElseThrow();
        assertTrue(after >= before + 2, before + " -> " + after);
    }

    @Test
    void obsidianHolds() {
        Crater.Terrain vault = terrain(p -> p.getY() >= 0 ? Crater.NOTHING : p.getX() > 1 ? 1200.0 : DIRT);
        assertTrue(Crater.pick(ON_GROUND, 6.0F, 10000, vault).stream().noneMatch(p -> p.getX() > 1));
    }

    @Test
    void sameBlastSameCrater() {
        assertEquals(Crater.pick(ON_GROUND, TNT, 80, FIELD), Crater.pick(ON_GROUND, TNT, 80, FIELD));
    }

    @Test
    void largeCratersAreSolidBowlsWithoutRayGaps() {
        for (float radius : new float[] {16.0F, 24.0F, 32.0F, 48.0F}) {
            int count = vanilla(ON_GROUND, radius, FIELD, 1L).size();
            List<BlockPos> crater = Crater.pick(ON_GROUND, radius, count, FIELD);
            assertEquals(count, crater.size(), "radius " + radius);
            Set<BlockPos> dug = new HashSet<>(crater);
            assertEquals(count, dug.size(), "duplicate block at radius " + radius);
            assertTrue(layer(crater, -1) > layer(crater, -2) && layer(crater, -2) > layer(crater, -3), "bowl taper at radius " + radius);
            for (BlockPos pos : crater) {
                assertTrue(pos.getY() == -1 || dug.contains(pos.above()), "overhang at " + pos + " (radius " + radius + ")");
            }
            // No un-broken pillar left stranded inside the crater by diverging rays.
            int minX = crater.stream().mapToInt(BlockPos::getX).min().orElseThrow();
            int maxX = crater.stream().mapToInt(BlockPos::getX).max().orElseThrow();
            int minY = crater.stream().mapToInt(BlockPos::getY).min().orElseThrow();
            int minZ = crater.stream().mapToInt(BlockPos::getZ).min().orElseThrow();
            int maxZ = crater.stream().mapToInt(BlockPos::getZ).max().orElseThrow();
            for (int y = -1; y >= minY; y--) {
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (!dug.contains(pos)) {
                            boolean walledIn = dug.contains(pos.north()) && dug.contains(pos.south())
                                && dug.contains(pos.east()) && dug.contains(pos.west());
                            assertTrue(!walledIn, "ray-gap pillar at " + pos + " (radius " + radius + ")");
                        }
                    }
                }
            }
        }
    }

    @Test
    void obsidianHoldsAgainstLargeBlasts() {
        Crater.Terrain vault = terrain(p -> p.getY() >= 0 ? Crater.NOTHING : p.getX() > 2 ? 1200.0 : DIRT);
        int count = vanilla(ON_GROUND, 24.0F, vault, 1L).size();
        assertTrue(Crater.pick(ON_GROUND, 24.0F, count, vault).stream().noneMatch(p -> p.getX() > 2));
    }

    @Test
    void rubbleBudgetAndPowerScaleWithBlastSize() {
        assertEquals(24, BlastShape.rubbleLimit(4.0F));
        assertTrue(BlastShape.rubbleLimit(16.0F) > 24);
        assertEquals(64, BlastShape.rubbleLimit(32.0F));
        assertEquals(64, BlastShape.rubbleLimit(48.0F));

        assertEquals(1.0, BlastShape.rubblePower(4.0F), 1.0E-6);
        assertTrue(BlastShape.rubblePower(16.0F) > 1.6);
        assertEquals(2.2, BlastShape.rubblePower(32.0F), 1.0E-6);
    }
}
