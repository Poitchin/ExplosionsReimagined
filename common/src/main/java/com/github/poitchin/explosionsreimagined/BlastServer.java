package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.github.poitchin.explosionsreimagined.blast.HotGround;
import com.github.poitchin.explosionsreimagined.network.BlastNetwork;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;

/** The server's part: tell clients about explosions. It reads what an explosion did and changes none of it. */
public final class BlastServer {
    /** Blocks named to clients per server tick, over all explosions, so a field of TNT doesn't flood the network. */
    private static final int BLOCKS_PER_TICK = 320;
    /** Explosions per tick that reach beyond vanilla's 64 blocks: past that they are one roar in the distance anyway. */
    private static final int FAR_PER_TICK = 48;
    private static final double VANILLA_RANGE = 64.0;
    /** Blocks go to players this much further off than they are drawn from: the camera may be nearer than the player. */
    private static final double DEBRIS_MARGIN = 16.0;

    private static int tick = -1;
    private static int blocksThisTick;
    private static int farThisTick;

    private BlastServer() {
    }

    /** What an explosion broke, kept on it ({@code ServerExplosionMixin}) from just before the blocks go. */
    public record Broken(long[] positions, int[] states) {
        public static final Broken NOTHING = new Broken(new long[0], new int[0]);
    }

    /** Implemented by {@code ServerExplosion} through the mixin. */
    public interface Recorder {
        Broken explosions_reimagined$broken();
    }

    /** How far away an explosion of this power is seen and heard, in blocks. TNT (4) reaches 288; huge blasts reach up to 720. */
    public static double range(float radius) {
        if (radius <= 6.0F) {
            return Math.clamp(96.0 + 48.0 * radius, VANILLA_RANGE, 384.0);
        }
        return Math.min(384.0 + Math.sqrt(radius - 6.0) * 52.0, 720.0);
    }

    /** How far away flying blocks can be made out, in blocks. Clients further off don't draw them. */
    public static double debrisRange(float radius) {
        return Math.min(64.0 + 8.0 * radius, 256.0);
    }

    /** An ordinary explosion, going by its sound: wind charges and other mods' special ones bring their own effects. */
    public static boolean isOrdinary(Holder<SoundEvent> sound) {
        return sound.value() == SoundEvents.GENERIC_EXPLODE.value();
    }

    /** Notes a sample of the blocks about to be broken. The list is final here: claim mods have had their say. */
    public static Broken sample(ServerLevel level, List<BlockPos> targets) {
        newTick(level);
        int wanted = Math.min(BlastPayload.MAX_BLOCKS, BLOCKS_PER_TICK - blocksThisTick);
        if (wanted <= 0 || targets.isEmpty()) {
            return Broken.NOTHING;
        }
        LongArrayList positions = new LongArrayList(wanted);
        IntArrayList states = new IntArrayList(wanted);
        // An even stride over the list samples across the whole blast whether it is in vanilla's hash order or our
        // crater order. Two passes at most: air (much of the list) is passed over without counting.
        int solid = 0;
        for (BlockPos pos : targets) {
            if (isDebris(level.getBlockState(pos))) {
                solid++;
            }
        }
        if (solid == 0) {
            return Broken.NOTHING;
        }
        double stride = Math.max(1.0, (double) solid / wanted);
        double next = 0.0;
        int seen = 0;
        for (BlockPos pos : targets) {
            BlockState state = level.getBlockState(pos);
            if (!isDebris(state)) {
                continue;
            }
            if (seen++ >= next && positions.size() < wanted) {
                next += stride;
                positions.add(pos.asLong());
                states.add(Block.getId(state));
            }
        }
        blocksThisTick += positions.size();
        return new Broken(positions.toLongArray(), states.toIntArray());
    }

    private static boolean isDebris(BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty() && !(state.getBlock() instanceof TntBlock);
    }

    /** After an explosion: tells everyone in range who has the mod. */
    public static void exploded(ServerLevel level, ServerExplosion explosion, Holder<SoundEvent> sound, boolean silent, Cause cause) {
        if (!isOrdinary(sound) || explosion.radius() <= 0.0F) {
            return;
        }
        HotGround.add(level, explosion.center(), explosion.radius(), cause);
        newTick(level);
        double range = range(explosion.radius());
        boolean far = farThisTick++ < FAR_PER_TICK;
        double reach = far ? range : Math.min(range, VANILLA_RANGE);
        Broken broken = ((Recorder) explosion).explosions_reimagined$broken();
        BlastPayload near = null;
        BlastPayload distant = null;
        double debrisReach = debrisRange(explosion.radius()) + DEBRIS_MARGIN;
        for (ServerPlayer player : level.players()) {
            double distance = player.distanceToSqr(explosion.center());
            if (distance >= reach * reach) {
                continue;
            }
            if (distance < debrisReach * debrisReach) {
                if (near == null) {
                    near = new BlastPayload(explosion.center(), explosion.radius(), silent, cause, broken.positions(), broken.states());
                }
                BlastNetwork.send(player, near);
            } else {
                if (distant == null) {
                    distant = new BlastPayload(explosion.center(), explosion.radius(), silent, cause, Broken.NOTHING.positions(), Broken.NOTHING.states());
                }
                BlastNetwork.send(player, distant);
            }
        }
    }

    private static void newTick(ServerLevel level) {
        int now = level.getServer().getTickCount();
        if (now != tick) {
            tick = now;
            blocksThisTick = 0;
            farThisTick = 0;
        }
    }
}
