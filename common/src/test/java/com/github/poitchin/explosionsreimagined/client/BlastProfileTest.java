package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.github.poitchin.explosionsreimagined.blast.Heat;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BlastProfileTest {
    private static final Path SHIPPED = Path.of("src/main/resources/assets/explosions_reimagined/blast_profiles");
    private static Map<Identifier, BlastProfile> shipped;
    private static List<BlastProfile> sorted;

    @BeforeAll
    static void load() throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        shipped = new TreeMap<>();
        try (Stream<Path> files = Files.list(SHIPPED)) {
            for (Path file : files.toList()) {
                shipped.put(Identifier.parse("explosions_reimagined:" + file.getFileName().toString().replace(".json", "")), parse(Files.readString(file)));
            }
        }
        sorted = BlastProfiles.sorted(shipped);
    }

    private static BlastProfile parse(String json) {
        return BlastProfile.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(json)).getOrThrow();
    }

    private static BlastProfile named(String name) {
        return shipped.get(Identifier.parse("explosions_reimagined:" + name));
    }

    private static BlastProfile of(EntityType<?> type, boolean charged) {
        return BlastProfiles.find(sorted, new Cause(type, null, null, charged, false));
    }

    /** The server has no profiles, so it keeps its own list of how hot each kind leaves the ground. */
    @Test
    void theServerKnowsHowHotEachIs() {
        for (Cause cause : List.of(Cause.UNKNOWN, new Cause(EntityTypes.TNT, null, null, false, false), new Cause(EntityTypes.CREEPER, null, null, false, false),
            new Cause(EntityTypes.CREEPER, null, null, true, false), new Cause(EntityTypes.END_CRYSTAL, null, null, false, false),
            new Cause(EntityTypes.FIREBALL, null, null, false, true), new Cause(EntityTypes.SULFUR_CUBE, null, null, false, false),
            new Cause(EntityTypes.WITHER, null, null, false, false), new Cause(EntityTypes.WITHER_SKULL, null, null, false, false),
            new Cause(null, Blocks.RESPAWN_ANCHOR, null, false, true))) {
            assertEquals(Scorch.heat(BlastProfiles.find(sorted, cause)), Heat.of(cause), cause.toString());
        }
        // Tags, as the one for beds, aren't loaded here.
        assertEquals(Scorch.heat(named("bed")), Heat.of(new Cause(null, Blocks.BED.pick(DyeColor.RED), null, false, true)));
    }

    @Test
    void everyKindFindsItsOwn() {
        assertEquals(named("creeper"), of(EntityTypes.CREEPER, false));
        assertEquals(named("end_crystal"), of(EntityTypes.END_CRYSTAL, false));
        assertEquals(named("fireball"), of(EntityTypes.FIREBALL, false));
        assertEquals(named("wither_skull"), of(EntityTypes.WITHER_SKULL, false));
        assertEquals(named("wither"), of(EntityTypes.WITHER, false));
        assertEquals(named("sulfur_cube"), of(EntityTypes.SULFUR_CUBE, false));
        assertEquals(named("respawn_anchor"), BlastProfiles.find(sorted, new Cause(null, Blocks.RESPAWN_ANCHOR, null, false, true)));
    }

    @Test
    void inWaterIsOptional() {
        assertEquals(BlastProfile.InWater.USUAL, parse("{}").water());
        BlastProfile.InWater water = parse("{\"water\": {\"steam\": 0.5, \"plume\": 2, \"foam\": \"#FF0000\"}}").water();
        assertEquals(0.5F, water.steam());
        assertEquals(2.0F, water.plume());
        assertEquals(1.0F, water.bubbles());
        assertEquals(0xFF0000, water.foam());
    }

    @Test
    void onlyHotKindsSteam() {
        assertEquals(0.0F, BlastProfile.USUAL.water().steam());
        assertTrue(named("bed").water().steam() > 0.0F);
        assertTrue(named("respawn_anchor").water().steam() > 0.0F);
        assertTrue(named("fireball").water().steam() > 0.0F);
        assertEquals(0.0F, named("creeper").water().steam());
    }

    @Test
    void theClosestFitWins() {
        assertEquals(named("charged_creeper"), of(EntityTypes.CREEPER, true));
        assertNotEquals(named("creeper"), named("charged_creeper"));
    }

    @Test
    void tntAndTheUnknownKeepTheUsualLook() {
        assertEquals(BlastProfile.USUAL, of(EntityTypes.TNT, false));
        assertEquals(BlastProfile.USUAL, of(EntityTypes.TNT_MINECART, false));
        assertEquals(BlastProfile.USUAL, BlastProfiles.find(sorted, Cause.UNKNOWN));
    }

    @Test
    void anEmptyProfileIsTheUsualForAll() {
        assertEquals(BlastProfile.USUAL, parse("{}"));
        assertTrue(parse("{}").when().fits(Cause.UNKNOWN));
    }

    @Test
    void modsCanGoByDamage() {
        BlastProfile nuke = parse("{\"when\": {\"damage\": \"somemod:nuke\"}, \"shake\": 2}");
        assertTrue(nuke.when().fits(new Cause(null, null, Identifier.parse("somemod:nuke"), false, false)));
        assertTrue(!nuke.when().fits(new Cause(null, null, Identifier.parse("minecraft:explosion"), false, false)));
    }
}
