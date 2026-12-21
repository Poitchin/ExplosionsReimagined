package com.github.poitchin.explosionsreimagined.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

class BoomCommandTest {
    private record Harness(
        CommandDispatcher<Object> dispatcher,
        BoomConfig config,
        AtomicInteger saves,
        AtomicInteger opens,
        List<Component> messages
    ) {
        int run(String input) throws CommandSyntaxException {
            return this.dispatcher.execute(input, new Object());
        }

        TranslatableContents lastMessage() {
            return assertInstanceOf(TranslatableContents.class, this.messages.getLast().getContents());
        }
    }

    private static Harness harness() {
        BoomConfig config = new BoomConfig();
        AtomicInteger saves = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        List<Component> messages = new ArrayList<>();
        CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
        dispatcher.register(BoomCommand.build(() -> config, saves::incrementAndGet, opens::incrementAndGet, (source, message) -> messages.add(message)));
        return new Harness(dispatcher, config, saves, opens, messages);
    }

    /** Adding a field to {@link BoomConfig} without wiring it into {@link BoomCommand} should fail the build. */
    @Test
    void coversEveryConfigField() {
        Set<String> expected = new HashSet<>();
        for (Field field : BoomConfig.class.getFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                expected.add(toSnakeCase(field.getName()));
            }
        }
        Set<String> actual = new HashSet<>();
        for (BoomCommand.Setting setting : BoomCommand.SETTINGS) {
            actual.add(setting.name());
        }
        assertEquals(expected, actual);
    }

    @Test
    void bareAndConfigOpenScreen() throws CommandSyntaxException {
        Harness h = harness();
        assertEquals(1, h.run("explosions"));
        assertEquals(1, h.run("explosions config"));
        assertEquals(2, h.opens().get());
        assertEquals(0, h.saves().get());
        assertTrue(h.messages().isEmpty());
    }

    @Test
    void queriesAndSetsBooleanSettings() throws CommandSyntaxException {
        Harness h = harness();

        assertEquals(1, h.run("explosions flash"));
        assertEquals("commands.explosions_reimagined.query", h.lastMessage().getKey());
        assertEquals("flash", h.lastMessage().getArgs()[0]);
        assertEquals("true", h.lastMessage().getArgs()[1]);
        assertEquals(0, h.saves().get());

        assertEquals(1, h.run("explosions enabled false"));
        assertFalse(h.config().enabled);
        assertEquals("commands.explosions_reimagined.set", h.lastMessage().getKey());
        assertEquals("enabled", h.lastMessage().getArgs()[0]);
        assertEquals("false", h.lastMessage().getArgs()[1]);
        assertEquals(1, h.saves().get());

        assertEquals(1, h.run("explosions shockwave false"));
        assertEquals(1, h.run("explosions mushroom_clouds false"));
        assertEquals(1, h.run("explosions delayed_sound false"));
        assertFalse(h.config().shockwave);
        assertFalse(h.config().mushroomClouds);
        assertFalse(h.config().delayedSound);
        assertEquals(4, h.saves().get());
    }

    @Test
    void queriesAndSetsMultiplierSettings() throws CommandSyntaxException {
        Harness h = harness();

        assertEquals(1, h.run("explosions smoke"));
        assertEquals("commands.explosions_reimagined.query", h.lastMessage().getKey());
        assertEquals("smoke", h.lastMessage().getArgs()[0]);
        assertEquals("1.0", h.lastMessage().getArgs()[1]);

        assertEquals(1, h.run("explosions smoke 1.5"));
        assertEquals(1.5F, h.config().smoke);
        assertEquals("commands.explosions_reimagined.set", h.lastMessage().getKey());
        assertEquals("1.5", h.lastMessage().getArgs()[1]);

        assertEquals(1, h.run("explosions debris 0"));
        assertEquals(0.0F, h.config().debris);
        assertEquals("0.0", h.lastMessage().getArgs()[1]);

        assertEquals(1, h.run("explosions camera_shake 2"));
        assertEquals(2.0F, h.config().cameraShake);
        assertEquals("2.0", h.lastMessage().getArgs()[1]);
        assertEquals(3, h.saves().get());
    }

    @Test
    void rejectsOutOfRangeMultipliers() {
        Harness h = harness();
        assertThrows(CommandSyntaxException.class, () -> h.run("explosions smoke -0.1"));
        assertThrows(CommandSyntaxException.class, () -> h.run("explosions camera_shake 2.1"));
        assertEquals(1.0F, h.config().smoke);
        assertEquals(1.0F, h.config().cameraShake);
        assertEquals(0, h.saves().get());
    }

    @Test
    void resetsSingleOrAllSettings() throws CommandSyntaxException {
        Harness h = harness();
        h.run("explosions smoke 0.25");
        h.run("explosions flash false");
        h.run("explosions camera_shake 1.75");

        assertEquals(1, h.run("explosions reset smoke"));
        assertEquals(1.0F, h.config().smoke);
        assertFalse(h.config().flash);
        assertEquals(1.75F, h.config().cameraShake);
        assertEquals("commands.explosions_reimagined.reset", h.lastMessage().getKey());
        assertEquals("smoke", h.lastMessage().getArgs()[0]);
        assertEquals("1.0", h.lastMessage().getArgs()[1]);

        assertEquals(1, h.run("explosions reset"));
        assertTrue(h.config().flash);
        assertEquals(1.0F, h.config().cameraShake);
        assertEquals("commands.explosions_reimagined.reset.all", h.lastMessage().getKey());
        assertEquals(5, h.saves().get());
    }

    @Test
    void suggestsSubcommandsAndBooleanValues() {
        Harness h = harness();
        Set<String> topLevel = suggestions(h.dispatcher(), "explosions ");
        assertTrue(topLevel.contains("config"));
        assertTrue(topLevel.contains("reset"));
        assertTrue(topLevel.contains("smoke"));
        assertTrue(topLevel.contains("camera_shake"));
        assertTrue(topLevel.contains("mushroom_clouds"));

        Set<String> resetTargets = suggestions(h.dispatcher(), "explosions reset ");
        assertEquals(BoomCommand.SETTINGS.size(), resetTargets.size());
        assertTrue(resetTargets.contains("delayed_sound"));

        Set<String> boolValues = suggestions(h.dispatcher(), "explosions flash ");
        assertEquals(Set.of("false", "true"), boolValues);
    }

    private static Set<String> suggestions(CommandDispatcher<Object> dispatcher, String input) {
        var parse = dispatcher.parse(input, new Object());
        return dispatcher.getCompletionSuggestions(parse).join().getList().stream()
            .map(Suggestion::getText)
            .collect(java.util.stream.Collectors.toSet());
    }

    private static String toSnakeCase(String camelCase) {
        return camelCase.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
