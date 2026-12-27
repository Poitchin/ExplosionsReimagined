package com.github.poitchin.explosionsreimagined.gametest;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.blast.BlastRules;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.github.poitchin.explosionsreimagined.blast.HotGround;
import com.github.poitchin.explosionsreimagined.network.BlastNetwork;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * Real explosions in a real level, each set off twice with the same luck: once as vanilla's, once as ours. What they cost
 * the world and the creatures in it must be the same. Run with {@code ./gradlew :neoforge:runGameTestServer}.
 */
@Mod(ExplosionsReimagined.MOD_ID)
public class BalanceTests {
    private static final int HALF = 11;
    private static final int DEPTH = 9;
    private static final int HEIGHT = 9;

    private static final Map<String, Consumer<GameTestHelper>> TESTS = new LinkedHashMap<>();

    static {
        TESTS.put("same_cost_as_vanilla", BalanceTests::sameCostAsVanilla);
        TESTS.put("chests_and_tnt_as_in_vanilla", BalanceTests::chestsAndTnt);
        TESTS.put("extras_only_when_asked", BalanceTests::extrasOnlyWhenAsked);
        TESTS.put("rubble_replaces_drops", BalanceTests::rubbleReplacesDrops);
        TESTS.put("no_griefing_no_damage", BalanceTests::noGriefing);
        TESTS.put("claims_are_respected", BalanceTests::claims);
        TESTS.put("clients_hear_what_exploded", BalanceTests::causes);
        TESTS.put("underwater_as_in_vanilla", BalanceTests::underwater);
        TESTS.put("waterline_as_in_vanilla", BalanceTests::waterline);
        TESTS.put("craters_burn_only_when_asked", BalanceTests::hotCraters);
    }

    public BalanceTests(IEventBus modBus) {
        modBus.addListener(RegisterEvent.class, event -> event.register(Registries.TEST_FUNCTION,
            registry -> TESTS.forEach((name, test) -> registry.register(ExplosionsReimagined.id(name), test))));
        modBus.addListener(RegisterGameTestsEvent.class, event -> {
            Holder<TestEnvironmentDefinition<?>> plain = event.registerEnvironment(ExplosionsReimagined.id("plain"));
            TESTS.forEach((name, test) -> event.registerTest(ExplosionsReimagined.id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, ExplosionsReimagined.id(name)),
                new TestData<>(plain, Identifier.withDefaultNamespace("empty"), 20, 0, true))));
        });
    }

    /** One explosion's cost. */
    private record Cost(int blocks, int items, float health, Vec3 push, Set<BlockPos> chests) {
    }

    /** Somewhere high above the test, so that nothing is in the way, with room to blow up. */
    private static final class Site {
        final ServerLevel level;
        final BlockPos middle;

        Site(GameTestHelper helper, int lane) {
            this.level = helper.getLevel();
            this.middle = new BlockPos(1000 + lane * 64, 200, 1000);
            for (int x = -2; x <= 2; x++) {
                for (int z = -2; z <= 2; z++) {
                    this.level.getChunk(this.middle.offset(x * 16, 0, z * 16));
                }
            }
        }

        Iterable<BlockPos> box() {
            return BlockPos.betweenClosed(this.middle.offset(-HALF, -DEPTH, -HALF), this.middle.offset(HALF, HEIGHT, HALF));
        }

        AABB around() {
            return new AABB(this.middle).inflate(40.0);
        }

        /** Fills the box from positions relative to its middle, and clears away what is lying about. */
        void build(Function<BlockPos, BlockState> ground) {
            this.level.getEntities((Entity) null, this.around(), e -> true).forEach(Entity::discard);
            for (BlockPos pos : this.box()) {
                this.level.setBlock(pos, ground.apply(pos.subtract(this.middle)), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
            }
        }

        int count() {
            int count = 0;
            for (BlockPos pos : this.box()) {
                if (!this.level.getBlockState(pos).isAir()) {
                    count++;
                }
            }
            return count;
        }

        Set<BlockPos> find(Block block) {
            Set<BlockPos> found = new HashSet<>();
            for (BlockPos pos : this.box()) {
                if (this.level.getBlockState(pos).is(block)) {
                    found.add(pos.immutable());
                }
            }
            return found;
        }

        int items() {
            return this.level.getEntitiesOfClass(ItemEntity.class, this.around()).stream().mapToInt(e -> e.getItem().getCount()).sum();
        }

        void explode(float radius, Level.ExplosionInteraction interaction, long luck) {
            this.level.getRandom().setSeed(luck);
            this.level.explode(null, this.middle.getX() + 0.5, this.middle.getY() + 0.0625, this.middle.getZ() + 0.5, radius, interaction);
        }

        Cost cost(Function<BlockPos, BlockState> ground, float radius, long luck, boolean ours) {
            this.set(BlastRules.NATURAL_CRATERS, ours);
            this.build(ground);
            IronGolem golem = EntityTypes.IRON_GOLEM.create(this.level, EntitySpawnReason.COMMAND);
            golem.setNoAi(true);
            golem.setPos(this.middle.getX() + 4.5, this.middle.getY(), this.middle.getZ() + 0.5);
            this.level.addFreshEntity(golem);
            int before = this.count();
            Set<BlockPos> chests = this.find(Blocks.CHEST);
            this.explode(radius, Level.ExplosionInteraction.TNT, luck);
            chests.removeAll(this.find(Blocks.CHEST));
            Cost cost = new Cost(before - this.count(), this.items(), golem.getHealth(), golem.getDeltaMovement(), chests);
            golem.discard();
            return cost;
        }

        void set(GameRule<Boolean> rule, boolean on) {
            this.level.getGameRules().set(rule, on, this.level.getServer());
        }

        void finish() {
            this.build(p -> Blocks.AIR.defaultBlockState());
            this.set(BlastRules.NATURAL_CRATERS, true);
            this.set(BlastRules.SHATTER_GLASS, false);
            this.set(BlastRules.STRIP_LEAVES, false);
            this.set(BlastRules.RUBBLE, false);
            this.set(BlastRules.HOT_CRATERS, false);
            this.set(GameRules.MOB_GRIEFING, true);
        }
    }

    private static Function<BlockPos, BlockState> flat(Block block) {
        return p -> (p.getY() < 0 ? block : Blocks.AIR).defaultBlockState();
    }

    private static void check(GameTestHelper helper, boolean right, String otherwise) {
        if (!right) {
            throw helper.assertionException(Component.literal(otherwise));
        }
    }

    private static void sameCostAsVanilla(GameTestHelper helper) {
        Map<String, Function<BlockPos, BlockState>> grounds = new LinkedHashMap<>();
        grounds.put("dirt", flat(Blocks.DIRT));
        grounds.put("stone", flat(Blocks.STONE));
        grounds.put("dirt on stone", p -> (p.getY() >= 0 ? Blocks.AIR : p.getY() >= -2 ? Blocks.DIRT : Blocks.STONE).defaultBlockState());
        grounds.put("tunnel", p -> (p.getY() >= 0 && p.getY() < 3 && Math.abs(p.getZ()) <= 1 ? Blocks.AIR : Blocks.DIRT).defaultBlockState());
        grounds.put("wooden room", p -> (p.getY() < 0 || p.getY() == 4 || Math.abs(p.getX()) == 5 || Math.abs(p.getZ()) == 5 ? Blocks.OAK_PLANKS : Blocks.AIR).defaultBlockState());
        Site site = new Site(helper, 0);
        for (var ground : grounds.entrySet()) {
            for (float radius : new float[] {3.0F, 4.0F, 6.0F}) {
                Cost vanilla = site.cost(ground.getValue(), radius, 42L, false);
                Cost ours = site.cost(ground.getValue(), radius, 42L, true);
                String what = ground.getKey() + ", power " + radius + ": vanilla " + vanilla + ", ours " + ours;
                ExplosionsReimagined.LOG.info("[balance] {}", what);
                check(helper, vanilla.blocks > 0, "Nothing broke: " + what);
                check(helper, vanilla.equals(ours), what);
            }
        }
        site.finish();
        helper.succeed();
    }

    /** Under water vanilla breaks nothing: the water stops it. Nor may our craters. */
    private static void underwater(GameTestHelper helper) {
        Function<BlockPos, BlockState> pool = p -> (p.getY() < -4 ? Blocks.DIRT : p.getY() < 5 ? Blocks.WATER : Blocks.AIR).defaultBlockState();
        Site site = new Site(helper, 7);
        for (float radius : new float[] {3.0F, 4.0F, 6.0F}) {
            Cost vanilla = site.cost(pool, radius, 42L, false);
            Cost ours = site.cost(pool, radius, 42L, true);
            String what = "under water, power " + radius + ": vanilla " + vanilla + ", ours " + ours;
            ExplosionsReimagined.LOG.info("[balance] {}", what);
            check(helper, vanilla.blocks == 0, "Something broke under water: " + what);
            check(helper, vanilla.equals(ours), what);
        }
        site.finish();
        helper.succeed();
    }

    /** At the edge of the water: what breaks is all above it, and the same as vanilla's. */
    private static void waterline(GameTestHelper helper) {
        // Water 3 deep with its top just under the blast, and a bank of dirt rising out of it on one side.
        Function<BlockPos, BlockState> shore = p -> (p.getY() < -3 || p.getX() >= 2 && p.getY() < 1 ? Blocks.DIRT
            : p.getY() < 0 ? Blocks.WATER : Blocks.AIR).defaultBlockState();
        Site site = new Site(helper, 8);
        for (float radius : new float[] {3.0F, 4.0F, 6.0F}) {
            Cost vanilla = site.cost(shore, radius, 42L, false);
            Cost ours = site.cost(shore, radius, 42L, true);
            String what = "at the waterline, power " + radius + ": vanilla " + vanilla + ", ours " + ours;
            ExplosionsReimagined.LOG.info("[balance] {}", what);
            check(helper, vanilla.blocks > 0, "Nothing broke: " + what);
            check(helper, vanilla.equals(ours), what);
        }
        site.finish();
        helper.succeed();
    }

    private static void chestsAndTnt(GameTestHelper helper) {
        Site site = new Site(helper, 1);
        // A chest in every fifth block of the surface: which of them break must not change, shape or no shape.
        Function<BlockPos, BlockState> ground = p -> (p.getY() >= 0 ? Blocks.AIR
            : p.getY() == -1 && Math.floorMod(p.getX() + p.getZ() * 2, 5) == 0 ? Blocks.CHEST : Blocks.DIRT).defaultBlockState();
        Cost vanilla = site.cost(ground, 4.0F, 7L, false);
        Cost ours = site.cost(ground, 4.0F, 7L, true);
        check(helper, !vanilla.chests.isEmpty(), "No chest broke");
        check(helper, vanilla.chests.equals(ours.chests) && vanilla.blocks == ours.blocks, "vanilla " + vanilla + ", ours " + ours);
        site.finish();
        helper.succeed();
    }

    private static void extrasOnlyWhenAsked(GameTestHelper helper) {
        Site site = new Site(helper, 2);
        Function<BlockPos, BlockState> ground = p -> (p.getY() < 0 ? Blocks.OBSIDIAN
            : p.getX() == 10 && p.getY() < 5 ? Blocks.GLASS
            : p.getX() == -6 && p.getY() < 5 ? Blocks.OAK_LEAVES
            : p.getZ() == 8 && p.getY() < 5 ? Blocks.BARRIER
            : p.getZ() == -6 && p.getY() < 5 ? Blocks.WATER
            : p.getZ() == -8 && p.getY() < 5 && Math.abs(p.getX()) <= 2 ? Blocks.GLASS
            : Blocks.AIR).defaultBlockState();
        for (boolean extras : new boolean[] {false, true}) {
            site.set(BlastRules.SHATTER_GLASS, extras);
            site.set(BlastRules.STRIP_LEAVES, extras);
            site.build(ground);
            Set<BlockPos> exposedGlass = site.find(Blocks.GLASS).stream().filter(p -> p.getX() == site.middle.getX() + 10).collect(Collectors.toSet());
            Set<BlockPos> shieldedGlass = site.find(Blocks.GLASS).stream().filter(p -> p.getZ() == site.middle.getZ() - 8).collect(Collectors.toSet());
            int barriers = site.find(Blocks.BARRIER).size();
            int obsidian = site.find(Blocks.OBSIDIAN).size();
            int leaves = site.find(Blocks.OAK_LEAVES).size();
            site.explode(4.0F, Level.ExplosionInteraction.TNT, 3L);
            Set<BlockPos> remainingGlass = site.find(Blocks.GLASS);
            long glassGone = exposedGlass.stream().filter(p -> !remainingGlass.contains(p)).count();
            long shieldedGone = shieldedGlass.stream().filter(p -> !remainingGlass.contains(p)).count();
            int leavesGone = leaves - site.find(Blocks.OAK_LEAVES).size();
            ExplosionsReimagined.LOG.info("[balance] extras {}: {} of {} glass, {} of {} leaves", extras, glassGone, exposedGlass.size(), leavesGone, leaves);
            check(helper, extras ? glassGone > 10 : glassGone == 0, "extras " + extras + ", glass gone " + glassGone);
            check(helper, shieldedGone == 0, "Water-shielded glass broke: " + shieldedGone);
            check(helper, barriers == site.find(Blocks.BARRIER).size(), "Barrier broke");
            check(helper, !extras || leavesGone > 5, "leaves gone " + leavesGone);
            check(helper, obsidian == site.find(Blocks.OBSIDIAN).size(), "Obsidian broke");
        }
        // A fiery explosion (bed / respawn anchor) must not ignite shattered windows or stripped leaves far outside the crater.
        // At power 5, vanilla reaches ~8.6 blocks; glass at +10 and leaves at -10 are only broken by the extra rules.
        site.build(p -> (p.getY() < 0 ? Blocks.OBSIDIAN
            : p.getX() == 10 && p.getY() < 5 ? Blocks.GLASS
            : p.getX() == -10 && p.getY() < 5 ? Blocks.OAK_LEAVES
            : Blocks.AIR).defaultBlockState());
        Set<BlockPos> distantGlass = site.find(Blocks.GLASS);
        Set<BlockPos> distantLeaves = site.find(Blocks.OAK_LEAVES);
        site.level.getRandom().setSeed(9L);
        site.level.explode(null, site.middle.getX() + 0.5, site.middle.getY() + 0.0625, site.middle.getZ() + 0.5, 5.0F, true, Level.ExplosionInteraction.BLOCK);
        check(helper, distantGlass.stream().anyMatch(p -> site.level.getBlockState(p).isAir()), "Fiery blast did not shatter glass");
        check(helper, distantLeaves.stream().anyMatch(p -> site.level.getBlockState(p).isAir()), "Fiery blast did not strip distant leaves");
        check(helper, distantGlass.stream().noneMatch(p -> site.level.getBlockState(p).is(Blocks.FIRE)), "Fire spawned at shattered glass");
        check(helper, distantLeaves.stream().noneMatch(p -> site.level.getBlockState(p).is(Blocks.FIRE)), "Fire spawned at stripped leaves");

        // A water-damped respawn anchor breaks no blocks in vanilla and must not shatter glass either.
        site.build(ground);
        Set<BlockPos> anchorGlass = site.find(Blocks.GLASS).stream().filter(p -> p.getX() == site.middle.getX() + 10).collect(Collectors.toSet());
        ServerPlayer player = mockPlayer(site.level);
        try {
            site.level.setBlockAndUpdate(site.middle, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 1));
            site.level.setBlockAndUpdate(site.middle.above(), Blocks.WATER.defaultBlockState());
            site.level.getBlockState(site.middle).useWithoutItem(site.level, player, new BlockHitResult(Vec3.atCenterOf(site.middle), Direction.UP, site.middle, false));
        } finally {
            site.level.getServer().getPlayerList().remove(player);
        }
        check(helper, anchorGlass.stream().allMatch(p -> site.level.getBlockState(p).is(Blocks.GLASS)), "Water-damped respawn anchor shattered glass");

        // Small blasts (e.g. Ghast fireball, power 1) still shatter nearby windows when the rule is on.
        site.build(p -> (p.getY() < 0 ? Blocks.OBSIDIAN : p.getX() == 3 && p.getY() < 3 && Math.abs(p.getZ()) <= 1 ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
        int nearGlass = site.find(Blocks.GLASS).size();
        site.explode(1.0F, Level.ExplosionInteraction.TNT, 10L);
        check(helper, site.find(Blocks.GLASS).size() < nearGlass, "Small blast did not shatter nearby glass");
        site.finish();
        helper.succeed();
    }

    private static void rubbleReplacesDrops(GameTestHelper helper) {
        Site site = new Site(helper, 3);
        site.set(BlastRules.RUBBLE, true);
        site.build(flat(Blocks.DIRT));
        ServerPlayer player = mockPlayer(site.level);
        player.setPos(site.middle.getX() + 10.0, site.middle.getY(), site.middle.getZ());
        Set<Long> sampled = new HashSet<>();
        BlastNetwork.Platform real = BlastNetwork.getPlatform();
        BlastNetwork.setPlatform(new BlastNetwork.Platform() {
            @Override
            public boolean canSend(ServerPlayer to, CustomPacketPayload.Type<?> type) {
                return true;
            }

            @Override
            public void send(ServerPlayer to, CustomPacketPayload payload) {
                if (to == player && payload instanceof BlastPayload blast) {
                    for (long pos : blast.positions()) {
                        sampled.add(pos);
                    }
                }
            }
        });
        int before = site.count();
        try {
            site.explode(4.0F, Level.ExplosionInteraction.TNT, 5L);
        } finally {
            BlastNetwork.setPlatform(real);
            site.level.getServer().getPlayerList().remove(player);
        }
        List<FallingBlockEntity> rubble = site.level.getEntitiesOfClass(FallingBlockEntity.class, site.around());
        int broken = before - site.count();
        ExplosionsReimagined.LOG.info("[balance] rubble: {} broken, {} thrown, {} dropped", broken, rubble.size(), site.items());
        check(helper, !rubble.isEmpty(), "No rubble");
        check(helper, broken == rubble.size() + site.items(), broken + " broken, but " + rubble.size() + " thrown and " + site.items() + " dropped");
        check(helper, rubble.stream().noneMatch(e -> sampled.contains(e.blockPosition().asLong())), "Thrown rubble duplicated in debris payload");

        // Unobtainable and infested blocks must never be thrown as rubble.
        site.build(p -> (p.getY() >= 0 ? Blocks.AIR : (p.getX() + p.getZ() & 1) == 0 ? Blocks.BUDDING_AMETHYST : Blocks.INFESTED_STONE).defaultBlockState());
        site.explode(4.0F, Level.ExplosionInteraction.TNT, 6L);
        List<FallingBlockEntity> forbidden = site.level.getEntitiesOfClass(FallingBlockEntity.class, site.around());
        check(helper, forbidden.isEmpty(), "Forbidden blocks thrown as rubble: " + forbidden.size());

        // Snowy grass blocks must drop their snowy state when thrown, or they land with untinted grey tops.
        BlockState snowyGrass = Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true);
        site.build(p -> p.getY() < 0 ? snowyGrass : Blocks.AIR.defaultBlockState());
        site.explode(4.0F, Level.ExplosionInteraction.TNT, 8L);
        List<FallingBlockEntity> grassy = site.level.getEntitiesOfClass(FallingBlockEntity.class, site.around());
        check(helper, !grassy.isEmpty(), "No grass rubble");
        check(helper, grassy.stream().noneMatch(e -> e.getBlockState().getValue(BlockStateProperties.SNOWY)), "Rubble kept snowy=true");
        site.finish();
        helper.succeed();
    }

    private static ServerPlayer mockPlayer(ServerLevel level) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "test-mock-player"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
            @Override
            public GameType gameMode() {
                return GameType.CREATIVE;
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }

    /** Real beds, anchors, crystals and charged creepers: is each one's blast sent to players as what it was? */
    private static void causes(GameTestHelper helper) {
        Site site = new Site(helper, 5);
        site.build(flat(Blocks.STONE));
        ServerPlayer player = mockPlayer(site.level);
        player.setPos(site.middle.getX() + 10.0, site.middle.getY(), site.middle.getZ());
        List<Cause> told = new ArrayList<>();
        BlastNetwork.Platform real = BlastNetwork.getPlatform();
        BlastNetwork.setPlatform(new BlastNetwork.Platform() {
            @Override
            public boolean canSend(ServerPlayer to, CustomPacketPayload.Type<?> type) {
                return true;
            }

            @Override
            public void send(ServerPlayer to, CustomPacketPayload payload) {
                if (to == player && payload instanceof BlastPayload blast) {
                    told.add(blast.cause());
                }
            }
        });
        try {
            BlockPos pos = site.middle;
            site.level.setBlockAndUpdate(pos, Blocks.RESPAWN_ANCHOR.defaultBlockState().setValue(RespawnAnchorBlock.CHARGE, 1));
            site.level.getBlockState(pos).useWithoutItem(site.level, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));

            // Beds only explode in other dimensions; what they do then can be asked for here.
            Block bed = Blocks.BED.pick(DyeColor.RED);
            Method explode = BedBlock.class.getDeclaredMethod("destroyOnUse", BlockState.class, Level.class, BlockPos.class, Player.class);
            explode.setAccessible(true);
            explode.invoke(bed, bed.defaultBlockState(), site.level, pos, player);

            EndCrystal crystal = new EndCrystal(site.level, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            site.level.addFreshEntity(crystal);
            crystal.hurtServer(site.level, site.level.damageSources().generic(), 1.0F);

            Creeper creeper = EntityTypes.CREEPER.create(site.level, EntitySpawnReason.COMMAND);
            creeper.thunderHit(site.level, EntityTypes.LIGHTNING_BOLT.create(site.level, EntitySpawnReason.COMMAND));
            site.level.explode(creeper, pos.getX(), pos.getY(), pos.getZ(), 6.0F, Level.ExplosionInteraction.MOB);
            site.level.explode(null, pos.getX(), pos.getY(), pos.getZ(), 2.0F, Level.ExplosionInteraction.NONE);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        } finally {
            BlastNetwork.setPlatform(real);
            site.level.getServer().getPlayerList().remove(player);
        }
        ExplosionsReimagined.LOG.info("[balance] causes: {}", told);
        check(helper, told.size() == 5, told.size() + " blasts told: " + told);
        check(helper, told.get(0).block() == Blocks.RESPAWN_ANCHOR && told.get(0).fire(), "anchor: " + told.get(0));
        check(helper, told.get(1).block() instanceof BedBlock && told.get(1).fire(), "bed: " + told.get(1));
        check(helper, told.get(2).entity() == EntityTypes.END_CRYSTAL && told.get(2).block() == null, "crystal: " + told.get(2));
        check(helper, told.get(3).entity() == EntityTypes.CREEPER && told.get(3).charged(), "creeper: " + told.get(3));
        check(helper, told.get(4).entity() == null && told.get(4).block() == null, "nothing: " + told.get(4));
        site.finish();
        helper.succeed();
    }

    /** What mods that protect land do on NeoForge: strike their blocks from the list, or call the whole explosion off. */
    private static void claims(GameTestHelper helper) {
        Site site = new Site(helper, 6);
        site.set(BlastRules.SHATTER_GLASS, true);
        site.set(BlastRules.RUBBLE, true);
        int border = site.middle.getX() + 1;
        Consumer<ExplosionEvent.Detonate> claim = event -> event.getAffectedBlocks().removeIf(pos -> pos.getX() > border);
        Consumer<ExplosionEvent.Start> ban = event -> event.setCanceled(true);
        site.build(p -> (p.getY() < 0 ? Blocks.DIRT : p.getX() == 8 ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Detonate.class, claim);
        Set<BlockPos> earth = site.find(Blocks.DIRT);
        int glass = site.find(Blocks.GLASS).size();
        try {
            site.explode(4.0F, Level.ExplosionInteraction.TNT, 11L);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        earth.removeAll(site.find(Blocks.DIRT));
        long claimed = earth.stream().filter(pos -> pos.getX() > border).count();
        check(helper, earth.size() > 10, "Only " + earth.size() + " broke outside the claim");
        check(helper, claimed == 0 && glass == site.find(Blocks.GLASS).size(), claimed + " blocks broke in the claim");

        int before = site.count();
        NeoForge.EVENT_BUS.addListener(ExplosionEvent.Start.class, ban);
        try {
            site.explode(4.0F, Level.ExplosionInteraction.TNT, 12L);
        } finally {
            NeoForge.EVENT_BUS.unregister(ban);
        }
        check(helper, before == site.count(), "An explosion that was called off broke something");
        site.finish();
        helper.succeed();
    }

    private static void hotCraters(GameTestHelper helper) {
        Site site = new Site(helper, 9);
        check(helper, burnt(site, 0, 400, false, golem -> { }) == 0, "burnt with the rule off");
        int all = burnt(site, 0, 400, true, golem -> { });
        // Every 10 ticks at the most. The floor of a TNT crater glows for some 5 seconds, and burns a little shorter.
        check(helper, all >= 4 && all <= 12, "burnt " + all + " times in all");
        check(helper, burnt(site, 0, 100, true, golem -> golem.setShiftKeyDown(true)) == 0, "burnt while sneaking");
        check(helper, burnt(site, 0, 100, true, golem -> golem.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 999))) == 0, "burnt though fire resistant");
        check(helper, burnt(site, 0, 100, true, golem -> golem.setOnGround(false)) == 0, "burnt in the air");
        check(helper, burnt(site, 9, 100, true, golem -> { }) == 0, "burnt outside the crater");
        check(helper, burnt(site, 0, 100, true, golem -> {
            tick(site.level, 60);
            site.level.setBlockAndUpdate(golem.blockPosition(), Blocks.COBBLESTONE.defaultBlockState());
            golem.setPos(golem.getX(), golem.getY() + 1.0, golem.getZ());
        }) == 0, "burnt on a block put down later");
        check(helper, burnt(site, 0, 100, true, golem -> {
            tick(site.level, 60);
            BlockPos at = golem.blockPosition();
            site.level.setBlockAndUpdate(at, Blocks.WATER.defaultBlockState());
            tick(site.level, 20);
            site.level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
        }) == 0, "burnt though water had cooled it");
        site.finish();
        HotGround.tick(site.level);
        helper.succeed();
    }

    private static void tick(ServerLevel level, int ticks) {
        for (int i = 0; i < ticks; i++) {
            HotGround.tick(level);
        }
    }

    /** How many times someone this far from the middle of a TNT crater is hurt in as many ticks. */
    private static int burnt(Site site, int away, int ticks, boolean hot, Consumer<IronGolem> first) {
        // Off and on again, to forget the crater before.
        site.set(BlastRules.HOT_CRATERS, false);
        HotGround.tick(site.level);
        site.set(BlastRules.HOT_CRATERS, hot);
        site.build(flat(Blocks.DIRT));
        site.explode(4.0F, Level.ExplosionInteraction.TNT, 42L);
        BlockPos floor = site.middle.east(away);
        while (site.level.getBlockState(floor.below()).isAir()) {
            floor = floor.below();
        }
        IronGolem golem = EntityTypes.IRON_GOLEM.create(site.level, EntitySpawnReason.COMMAND);
        golem.setNoAi(true);
        golem.setPos(Vec3.atBottomCenterOf(floor));
        golem.setOnGround(true);
        site.level.addFreshEntity(golem);
        first.accept(golem);
        int times = 0;
        for (int i = 0; i < ticks; i++) {
            float before = golem.getHealth();
            HotGround.tick(site.level);
            golem.damageCooldownTime = Math.max(golem.damageCooldownTime - 1, 0);
            times += golem.getHealth() < before ? 1 : 0;
        }
        golem.discard();
        return times;
    }

    private static void noGriefing(GameTestHelper helper) {
        Site site = new Site(helper, 4);
        site.set(GameRules.MOB_GRIEFING, false);
        site.set(BlastRules.SHATTER_GLASS, true);
        site.set(BlastRules.RUBBLE, true);
        site.build(p -> (p.getY() < 0 ? Blocks.DIRT : p.getX() == 8 ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
        int before = site.count();
        Entity creeper = EntityTypes.CREEPER.create(site.level, EntitySpawnReason.COMMAND);
        creeper.setPos(site.middle.getX() + 0.5, site.middle.getY(), site.middle.getZ() + 0.5);
        site.level.addFreshEntity(creeper);
        site.level.explode(creeper, creeper.getX(), creeper.getY(), creeper.getZ(), 3.0F, Level.ExplosionInteraction.MOB);
        check(helper, before == site.count(), before - site.count() + " blocks broke");
        site.finish();
        helper.succeed();
    }
}
