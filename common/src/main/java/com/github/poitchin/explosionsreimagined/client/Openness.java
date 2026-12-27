package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * How much room a blast has in each direction. In a tunnel its fire and dust can only go along it, so they go further
 * and faster. Looked up as the explosion's packet arrives.
 *
 * @param room     for each of {@link #WAYS}, how far it is open, 0..1 of how far we looked
 * @param confined 0 in the open or on open ground, 1 in a tunnel or closed room
 */
public record Openness(float[] room, float confined) {
    private static final int COUNT = 96;
    private static final Vec3[] WAYS = ways();

    /** Directions spread evenly over a sphere. */
    private static Vec3[] ways() {
        Vec3[] ways = new Vec3[COUNT];
        for (int i = 0; i < COUNT; i++) {
            double y = 1.0 - 2.0 * (i + 0.5) / COUNT;
            double flat = Math.sqrt(1.0 - y * y);
            double angle = i * Math.PI * (3.0 - Math.sqrt(5.0));
            ways[i] = new Vec3(Math.cos(angle) * flat, y, Math.sin(angle) * flat);
        }
        return ways;
    }

    static @Nullable Openness around(ClientLevel level, Vec3 center, float radius) {
        if (!level.hasChunkAt(BlockPos.containing(center))) {
            return null;
        }
        float[] room = new float[COUNT];
        int blocked = 0;
        double look = Math.min(radius * 2.5, 20.0);
        for (int i = 0; i < COUNT; i++) {
            Vec3 way = WAYS[i];
            double far = 0.25;
            while (far < look && !Solids.at(level, center.x + way.x * far, center.y + 0.3 + way.y * far, center.z + way.z * far)) {
                far += 0.5;
            }
            room[i] = (float) Math.min(far / look, 1.0);
            if (blocked(far, look, radius)) {
                blocked++;
            }
        }
        return new Openness(room, Math.clamp(((float) blocked / COUNT - 0.66F) / 0.24F, 0.0F, 1.0F));
    }

    /**
     * Whether there is open sky over a blast, or will be once it has gone off: follows it straight up to see whether it gets
     * through what is there. To be called before its crater reaches this client. Leaves don't count, nor TNT, which blows up too.
     *
     * @param power the power of the blast, or of the biggest of them if there are more
     * @param total that of all of them as one: together they get through more, but none of them reaches further
     */
    static boolean toSky(@Nullable ClientLevel level, Vec3 center, float power, float total) {
        BlockPos start = BlockPos.containing(center);
        if (level == null || !level.hasChunkAt(start)) {
            return false;
        }
        return through(level, start, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start.getX(), start.getZ()), power, total);
    }

    /** @param top the height from which on there is nothing in the way */
    static boolean through(BlockGetter level, BlockPos start, int top, float power, float total) {
        BlockPos.MutableBlockPos pos = start.mutable();
        // What goes off in water comes up through it, but breaks nothing on the way.
        boolean wet = level.getFluidState(pos).is(FluidTags.WATER);
        double reach = power;
        double left = total;
        while (left > 0.0 && pos.move(Direction.UP).getY() < top) {
            BlockState state = level.getBlockState(pos);
            if (wet && state.getFluidState().is(FluidTags.WATER)) {
                continue;
            }
            reach -= toll(-1.0F);
            if (state.isAir() || state.getBlock() instanceof TntBlock) {
                left -= toll(-1.0F);
            } else if (wet || reach <= 0.0) {
                return false;
            } else {
                left -= toll(Math.max(state.getBlock().getExplosionResistance(), state.getFluidState().getExplosionResistance()));
            }
        }
        return left > 0.0;
    }

    /** The power a blast loses on its way through a block, by the block's resistance: vanilla's, which goes in steps of 0.3 blocks. Below 0 is air. */
    static double toll(float resistance) {
        return (0.225 + (resistance < 0.0F ? 0.0 : (resistance + 0.3) * 0.3)) / 0.3;
    }

    /** Whether there is something near in a direction. Having looked as far as we do and found nothing doesn't count, however big the blast. */
    static boolean blocked(double far, double look, float radius) {
        return far < look && far < radius * 1.5;
    }

    /** Whether it went off right up against something, 0..1, be it only a wall: there is a crater in that to smoke. */
    float against() {
        int close = 0;
        for (float far : this.room) {
            if (far < 0.2F) {
                close++;
            }
        }
        return Math.min(4.0F * close / COUNT, 1.0F);
    }

    /** A direction that likely leads out: the roomiest of a few, slightly off it. */
    Vec3 wayOut(RandomSource random) {
        int best = random.nextInt(COUNT);
        for (int i = 0; i < 7; i++) {
            int other = random.nextInt(COUNT);
            if (this.room[other] > this.room[best]) {
                best = other;
            }
        }
        return WAYS[best].add((random.nextDouble() - 0.5) * 0.12, (random.nextDouble() - 0.5) * 0.12, (random.nextDouble() - 0.5) * 0.12);
    }

    /** How much faster things go out along {@link #wayOut}. */
    double push() {
        return Mth.lerp(this.confined, 1.0, 2.6);
    }
}
