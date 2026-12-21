package com.github.poitchin.explosionsreimagined.blast;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BuddingAmethystBlock;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Which blocks an explosion breaks, where a {@link BlastRules rule} says it isn't simply vanilla's choice. Works on the
 * list vanilla made, before anything comes of it: so mods that protect land see, and can strike, what is really about to
 * break.
 */
public final class BlastShape {
    /**
     * The chosen blocks, along with any distant windows or leaves added outside the crater (which shouldn't catch fire
     * from fiery blasts like beds or respawn anchors).
     *
     * @param blocks  every block the explosion should break
     * @param fragile packed positions added by {@link BlastRules#SHATTER_GLASS} or {@link BlastRules#STRIP_LEAVES}, or null
     */
    public record Choice(List<BlockPos> blocks, @Nullable LongSet fragile) {
    }

    private static final float SMALLEST = 1.5F;
    private static final float LARGEST = 48.0F;
    /** Blasts shaped per tick; in a field of TNT going off, nobody can tell one crater from the next. */
    private static final int SHAPED_PER_TICK = 8;
    private static final int STRIPPED_PER_TICK = 8;
    /** Highest blast resistance glass or leaves may have to shatter/strip: spares barriers (in IMPERMEABLE) and reinforced glass. */
    private static final float MAX_FRAGILE_RESISTANCE = 1.0F;
    private static final int GLASS_SOUNDS = 4;
    private static final int RUBBLE_PER_BLAST = 24;
    private static final int RUBBLE_PER_TICK = 96;
    private static final float RUBBLE_SHARE = 0.35F;

    private static final TagKey<Block> GLASS_BLOCKS = common("glass_blocks");
    private static final TagKey<Block> GLASS_PANES = common("glass_panes");
    private static final TagKey<Block> ORES = common("ores");

    private static int tick = -1;
    private static int shaped;
    private static int stripped;
    private static int rubble;

    private BlastShape() {
    }

    private static TagKey<Block> common(String name) {
        return TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("c", name));
    }

    /**
     * Picks the blocks to break, given vanilla's choice.
     *
     * @param level      the server level
     * @param explosion  the explosion
     * @param calculator the damage calculator deciding resistance and breakability
     * @param vanilla    vanilla's chosen block list
     * @return the chosen blocks and any distant fragile additions
     */
    public static Choice choose(ServerLevel level, ServerExplosion explosion, ExplosionDamageCalculator calculator, List<BlockPos> vanilla) {
        newTick(level);
        float radius = explosion.radius();
        if (radius <= 0.0F || radius > LARGEST) {
            return new Choice(vanilla, null);
        }
        List<BlockPos> chosen = vanilla;
        if (radius >= SMALLEST && level.getGameRules().get(BlastRules.NATURAL_CRATERS) && shaped < SHAPED_PER_TICK && !vanilla.isEmpty()) {
            chosen = crater(level, explosion, calculator, vanilla);
        }
        boolean glass = level.getGameRules().get(BlastRules.SHATTER_GLASS);
        boolean leaves = level.getGameRules().get(BlastRules.STRIP_LEAVES);
        if ((glass || leaves) && stripped < STRIPPED_PER_TICK) {
            stripped++;
            return withGlassAndLeaves(level, explosion, calculator, chosen, glass, leaves);
        }
        return new Choice(chosen, null);
    }

    /** As many blocks as vanilla would break, but in the shape of a crater. */
    private static List<BlockPos> crater(ServerLevel level, ServerExplosion explosion, ExplosionDamageCalculator calculator, List<BlockPos> vanilla) {
        List<BlockPos> chosen = new ArrayList<>(vanilla.size());
        List<BlockPos> ground = new ArrayList<>(vanilla.size());
        for (BlockPos pos : vanilla) {
            // The rest stays as vanilla had it: air too, as that is where explosions with fire put it.
            (isGround(level, pos, level.getBlockState(pos)) ? ground : chosen).add(pos);
        }
        if (ground.isEmpty()) {
            return vanilla;
        }
        shaped++;
        List<BlockPos> picked = Crater.pick(explosion.center(), explosion.radius(), ground.size(), new Crater.Terrain() {
            @Override
            public float resistance(BlockPos pos) {
                if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                    return Float.MAX_VALUE;
                }
                Optional<Float> resistance = calculator.getBlockExplosionResistance(explosion, level, pos, level.getBlockState(pos), level.getFluidState(pos));
                return resistance.isPresent() ? Math.max(resistance.get(), 0.0F) : Crater.NOTHING;
            }

            @Override
            public boolean breakable(BlockPos pos, float power) {
                BlockState state = level.getBlockState(pos);
                return isGround(level, pos, state) && calculator.shouldBlockExplode(explosion, level, pos, state, power);
            }
        });
        chosen.addAll(picked);
        if (picked.size() < ground.size()) {
            // Out of reach from the lifted centre, but not from vanilla's: make up the number from those.
            Set<BlockPos> already = new HashSet<>(picked);
            ground.stream().filter(pos -> !already.contains(pos)).limit(ground.size() - picked.size()).forEach(chosen::add);
        }
        return chosen;
    }

    /**
     * Whether a block is plain ground or building, for which one will do as well as another. Not what players would count:
     * chests and the like, and TNT, break exactly when they would in vanilla. Nor grass and flowers, which aren't worth a
     * block of the crater.
     */
    private static boolean isGround(ServerLevel level, BlockPos pos, BlockState state) {
        return !state.isAir() && !state.hasBlockEntity() && !(state.getBlock() instanceof TntBlock) && !state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean isGlass(BlockState state) {
        return state.is(GLASS_BLOCKS) || state.is(GLASS_PANES) || state.is(BlockTags.IMPERMEABLE);
    }

    /** Adds the windows and leaves in the open around the blast. */
    private static Choice withGlassAndLeaves(ServerLevel level, ServerExplosion explosion, ExplosionDamageCalculator calculator,
        List<BlockPos> blocks, boolean glass, boolean leaves) {
        LongSet all = new LongOpenHashSet(blocks.size());
        for (BlockPos block : blocks) {
            all.add(block.asLong());
        }
        Vec3 center = explosion.center();
        BlockPos origin = BlockPos.containing(center);
        // If the blast origin itself is sealed (e.g. underwater or a water-damped respawn anchor), nothing escapes to shatter glass or strip leaves.
        if (!all.contains(origin.asLong()) && level.isInWorldBounds(origin) && level.isLoaded(origin)) {
            BlockState atOrigin = level.getBlockState(origin);
            if (calculator.getBlockExplosionResistance(explosion, level, origin, atOrigin, atOrigin.getFluidState()).orElse(0.0F) > MAX_FRAGILE_RESISTANCE) {
                return new Choice(blocks, null);
            }
        }
        List<BlockPos> chosen = new ArrayList<>(blocks);
        LongSet fragile = new LongOpenHashSet();
        RandomSource random = level.getRandom();
        float reachRadius = Math.min(explosion.radius(), 24.0F);
        double glassReach = reachRadius * 4.0;
        double leafReach = reachRadius * 2.5;
        double reach = glass ? glassReach : leafReach;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Vec3 ray : Rays.ALL) {
            long last = Long.MIN_VALUE;
            for (double far = 0.0; far < reach; far += 0.5) {
                pos.set(center.x + ray.x * far, center.y + ray.y * far, center.z + ray.z * far);
                long key = pos.asLong();
                if (key == last) {
                    continue;
                }
                last = key;
                if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) {
                    break;
                }
                if (all.contains(key)) {
                    continue;
                }
                BlockState state = level.getBlockState(pos);
                if (!state.getFluidState().isEmpty()) {
                    break;
                }
                if (state.isAir()) {
                    continue;
                }
                boolean goes;
                if (isGlass(state)) {
                    goes = glass;
                } else if (state.is(BlockTags.LEAVES)) {
                    goes = leaves && far < leafReach && random.nextDouble() < 1.0 - far / leafReach;
                } else if (state.getCollisionShape(level, pos).isEmpty()) {
                    continue;
                } else {
                    break;
                }
                if (!goes
                    || calculator.getBlockExplosionResistance(explosion, level, pos, state, state.getFluidState()).orElse(0.0F) > MAX_FRAGILE_RESISTANCE
                    || !calculator.shouldBlockExplode(explosion, level, pos, state, 0.1F)) {
                    break;
                }
                all.add(key);
                fragile.add(key);
                chosen.add(pos.immutable());
            }
        }
        return new Choice(chosen, fragile.isEmpty() ? null : fragile);
    }

    /**
     * Plays glass-breaking sounds for windows that survived claim mods and are about to break.
     * Blocks broken by explosions make no sound of their own, and a shattered window may be far from the blast.
     */
    public static void playGlassSounds(ServerLevel level, List<BlockPos> blocks) {
        if (!level.getGameRules().get(BlastRules.SHATTER_GLASS)) {
            return;
        }
        RandomSource random = level.getRandom();
        int heard = 0;
        for (BlockPos pos : blocks) {
            if (heard >= GLASS_SOUNDS) {
                return;
            }
            BlockState state = level.getBlockState(pos);
            if (isGlass(state) && state.getBlock().getExplosionResistance() <= MAX_FRAGILE_RESISTANCE && random.nextInt(3) == 0) {
                heard++;
                level.playSound(null, pos, SoundEvents.GLASS_BREAK, SoundSource.BLOCKS, 1.0F, 0.8F + random.nextFloat() * 0.4F);
            }
        }
    }

    /** Max falling-block rubble thrown by one blast: 24 for TNT, scaling smoothly up to 64 for huge craters. */
    static int rubbleLimit(float radius) {
        return radius <= 4.0F ? RUBBLE_PER_BLAST : Math.min(RUBBLE_PER_BLAST + Math.round((radius - 4.0F) * 1.5F), 64);
    }

    /** Throw speed multiplier for falling-block rubble so huge blasts arc debris past their wider crater rims. */
    static double rubblePower(float radius) {
        return Math.min(Math.sqrt(Math.max(radius, 0.25F) / 4.0), 2.2);
    }

    /** Throws out some of the blocks about to break as falling blocks. Those are gone by the time vanilla gets to them, so they drop nothing. */
    public static void throwRubble(ServerLevel level, ServerExplosion explosion, List<BlockPos> blocks) {
        newTick(level);
        if (!level.getGameRules().get(BlastRules.RUBBLE) || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK) {
            return;
        }
        int budget = Math.min(rubbleLimit(explosion.radius()), RUBBLE_PER_TICK - rubble);
        if (budget <= 0) {
            return;
        }
        List<BlockPos> eligible = new ArrayList<>();
        for (BlockPos pos : blocks) {
            if (isRubble(level, pos, level.getBlockState(pos))) {
                eligible.add(pos);
            }
        }
        if (eligible.isEmpty()) {
            return;
        }
        RandomSource random = level.getRandom();
        float expected = eligible.size() * RUBBLE_SHARE;
        int wanted = Math.min((int) expected + (random.nextFloat() < expected - (int) expected ? 1 : 0), budget);
        Vec3 center = explosion.center();
        double power = rubblePower(explosion.radius());
        // Partial Fisher-Yates so rubble is drawn evenly across the crater, not just from the innermost blocks.
        for (int i = 0; i < wanted; i++) {
            int pick = i + random.nextInt(eligible.size() - i);
            BlockPos pos = eligible.get(pick);
            eligible.set(pick, eligible.get(i));
            BlockState state = level.getBlockState(pos);
            if (!isRubble(level, pos, state)) {
                continue;
            }
            rubble++;
            Vec3 way = Vec3.atCenterOf(pos).subtract(center);
            double flat = Math.max(Math.sqrt(way.x * way.x + way.z * way.z), 0.5);
            double out = (0.08 + random.nextDouble() * 0.26) * power;
            BlockState thrown = state.hasProperty(BlockStateProperties.SNOWY) ? state.setValue(BlockStateProperties.SNOWY, false) : state;
            FallingBlockEntity block = FallingBlockEntity.fall(level, pos, thrown);
            block.setDeltaMovement(way.x / flat * out, (0.35 + random.nextDouble() * 0.4) * power, way.z / flat * out);
        }
    }

    /** Solid blocks that come down as themselves. Not ores or unobtainable/infested blocks, which would drop whole as if mined with Silk Touch. */
    private static boolean isRubble(ServerLevel level, BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        return isGround(level, pos, state) && state.isCollisionShapeFullBlock(level, pos) && state.getFluidState().isEmpty()
            && !state.is(ORES) && !state.is(BlockTags.LEAVES) && !isGlass(state) && !state.is(BlockTags.ICE)
            && !(block instanceof BuddingAmethystBlock) && !(block instanceof InfestedBlock);
    }

    private static void newTick(ServerLevel level) {
        int now = level.getServer().getTickCount();
        if (now != tick) {
            tick = now;
            shaped = 0;
            stripped = 0;
            rubble = 0;
        }
    }
}
