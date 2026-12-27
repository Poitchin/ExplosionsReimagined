package com.github.poitchin.explosionsreimagined.blast;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.serialization.Codec;
import java.util.function.BiConsumer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;

/** The world's switches for how blasts behave, as game rules: {@code /gamerule explosions_reimagined:natural_craters false}. */
public final class BlastRules {
    /** Round craters, and blasts that run along tunnels, breaking as many blocks as vanilla's. Off: vanilla's own craters. */
    public static final GameRule<Boolean> NATURAL_CRATERS = rule(true);
    /** Windows in sight of a blast shatter well beyond its crater. */
    public static final GameRule<Boolean> SHATTER_GLASS = rule(false);
    /** Leaves near a blast are torn off. */
    public static final GameRule<Boolean> STRIP_LEAVES = rule(false);
    /** Some of the broken blocks are thrown out whole and land again, instead of dropping as items. */
    public static final GameRule<Boolean> RUBBLE = rule(false);
    /** The ground of a fresh crater burns whoever stands on it, as magma blocks do, while its embers glow. */
    public static final GameRule<Boolean> HOT_CRATERS = rule(false);

    private BlastRules() {
    }

    /** Hands each rule to the loader, which knows when and how to register it. */
    public static void register(BiConsumer<Identifier, GameRule<?>> registry) {
        registry.accept(ExplosionsReimagined.id("natural_craters"), NATURAL_CRATERS);
        registry.accept(ExplosionsReimagined.id("shatter_glass"), SHATTER_GLASS);
        registry.accept(ExplosionsReimagined.id("strip_leaves"), STRIP_LEAVES);
        registry.accept(ExplosionsReimagined.id("rubble"), RUBBLE);
        registry.accept(ExplosionsReimagined.id("hot_craters"), HOT_CRATERS);
    }

    private static GameRule<Boolean> rule(boolean normally) {
        return new GameRule<>(GameRuleCategory.MISC, GameRuleType.BOOL, BoolArgumentType.bool(), GameRuleTypeVisitor::visitBoolean, Codec.BOOL,
            on -> on ? 1 : 0, normally, FeatureFlagSet.of());
    }
}
