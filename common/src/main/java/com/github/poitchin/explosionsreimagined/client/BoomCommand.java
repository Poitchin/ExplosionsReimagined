package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;

/**
 * The {@code /explosions} client command: opens the settings screen (bare or {@code config}), queries and changes each
 * setting in {@link BoomConfig}, or resets settings to their defaults.
 */
public final class BoomCommand {
    private static final String KEY = "commands.explosions_reimagined.";

    static final List<Setting> SETTINGS = List.of(
        bool("enabled", c -> c.enabled, (c, v) -> c.enabled = v),
        multiplier("smoke", c -> c.smoke, (c, v) -> c.smoke = v),
        multiplier("debris", c -> c.debris, (c, v) -> c.debris = v),
        bool("flash", c -> c.flash, (c, v) -> c.flash = v),
        bool("shockwave", c -> c.shockwave, (c, v) -> c.shockwave = v),
        bool("mushroom_clouds", c -> c.mushroomClouds, (c, v) -> c.mushroomClouds = v),
        bool("scorched_ground", c -> c.scorchedGround, (c, v) -> c.scorchedGround = v),
        multiplier("camera_shake", c -> c.cameraShake, (c, v) -> c.cameraShake = v),
        bool("delayed_sound", c -> c.delayedSound, (c, v) -> c.delayedSound = v)
    );

    private BoomCommand() {
    }

    public static <S> LiteralArgumentBuilder<S> build(BiConsumer<S, Component> feedback) {
        return build(BoomConfig::get, () -> BoomConfig.get().save(), BoomConfigScreen::openSoon, feedback);
    }

    static <S> LiteralArgumentBuilder<S> build(Supplier<BoomConfig> config, Runnable save, Runnable openScreen, BiConsumer<S, Component> feedback) {
        LiteralArgumentBuilder<S> reset = LiteralArgumentBuilder.<S>literal("reset")
            .executes(ctx -> {
                config.get().set(new BoomConfig());
                save.run();
                feedback.accept(ctx.getSource(), Component.translatable(KEY + "reset.all"));
                return 1;
            });
        for (Setting setting : SETTINGS) {
            reset.then(LiteralArgumentBuilder.<S>literal(setting.name())
                .executes(ctx -> {
                    BoomConfig current = config.get();
                    setting.reset(current, new BoomConfig());
                    save.run();
                    feedback.accept(ctx.getSource(), Component.translatable(KEY + "reset", setting.name(), setting.format(current)));
                    return 1;
                }));
        }

        LiteralArgumentBuilder<S> root = LiteralArgumentBuilder.<S>literal(ExplosionsReimagined.COMMAND)
            .executes(ctx -> {
                openScreen.run();
                return 1;
            })
            .then(LiteralArgumentBuilder.<S>literal("config")
                .executes(ctx -> {
                    openScreen.run();
                    return 1;
                }))
            .then(reset);
        for (Setting setting : SETTINGS) {
            root.then(setting.node(config, save, feedback));
        }
        return root;
    }

    private static Setting bool(String name, Predicate<BoomConfig> get, BiConsumer<BoomConfig, Boolean> set) {
        return new BoolSetting(name, get, set);
    }

    private static Setting multiplier(String name, FloatGetter get, FloatSetter set) {
        return new FloatSetting(name, get, set);
    }

    private static String formatFloat(float value) {
        return Float.toString(value == 0.0F ? 0.0F : value);
    }

    @FunctionalInterface
    private interface FloatGetter {
        float get(BoomConfig config);
    }

    @FunctionalInterface
    private interface FloatSetter {
        void set(BoomConfig config, float value);
    }

    sealed interface Setting {
        String name();

        String format(BoomConfig config);

        void reset(BoomConfig config, BoomConfig defaults);

        <S> LiteralArgumentBuilder<S> node(Supplier<BoomConfig> config, Runnable save, BiConsumer<S, Component> feedback);
    }

    private record BoolSetting(String name, Predicate<BoomConfig> get, BiConsumer<BoomConfig, Boolean> set) implements Setting {
        @Override
        public String format(BoomConfig config) {
            return Boolean.toString(this.get.test(config));
        }

        @Override
        public void reset(BoomConfig config, BoomConfig defaults) {
            this.set.accept(config, this.get.test(defaults));
        }

        @Override
        public <S> LiteralArgumentBuilder<S> node(Supplier<BoomConfig> config, Runnable save, BiConsumer<S, Component> feedback) {
            return LiteralArgumentBuilder.<S>literal(this.name)
                .executes(ctx -> {
                    feedback.accept(ctx.getSource(), Component.translatable(KEY + "query", this.name, this.format(config.get())));
                    return 1;
                })
                .then(RequiredArgumentBuilder.<S, Boolean>argument("value", BoolArgumentType.bool())
                    .executes(ctx -> {
                        boolean value = BoolArgumentType.getBool(ctx, "value");
                        this.set.accept(config.get(), value);
                        save.run();
                        feedback.accept(ctx.getSource(), Component.translatable(KEY + "set", this.name, Boolean.toString(value)));
                        return 1;
                    }));
        }
    }

    private record FloatSetting(String name, FloatGetter get, FloatSetter set) implements Setting {
        @Override
        public String format(BoomConfig config) {
            return formatFloat(this.get.get(config));
        }

        @Override
        public void reset(BoomConfig config, BoomConfig defaults) {
            this.set.set(config, this.get.get(defaults));
        }

        @Override
        public <S> LiteralArgumentBuilder<S> node(Supplier<BoomConfig> config, Runnable save, BiConsumer<S, Component> feedback) {
            return LiteralArgumentBuilder.<S>literal(this.name)
                .executes(ctx -> {
                    feedback.accept(ctx.getSource(), Component.translatable(KEY + "query", this.name, this.format(config.get())));
                    return 1;
                })
                .then(RequiredArgumentBuilder.<S, Float>argument("value", FloatArgumentType.floatArg(0.0F, BoomConfig.MOST))
                    .executes(ctx -> {
                        float raw = FloatArgumentType.getFloat(ctx, "value");
                        float value = raw == 0.0F ? 0.0F : raw;
                        this.set.set(config.get(), value);
                        save.run();
                        feedback.accept(ctx.getSource(), Component.translatable(KEY + "set", this.name, formatFloat(value)));
                        return 1;
                    }));
        }
    }
}
