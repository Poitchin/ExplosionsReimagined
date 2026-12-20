package com.github.poitchin.explosionsreimagined.network;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/**
 * An explosion, from the server to every client near enough to see or hear it. Vanilla's own packet stops at 64 blocks
 * and says only how many blocks went; this one goes further and says which, so clients can throw those very blocks
 * about. Only for show: damage, drops and knockback stay vanilla's.
 *
 * @param center    where it went off, exactly as in vanilla's packet (clients near enough to get both match them by it)
 * @param radius    its power (TNT is 4)
 * @param silent    whether vanilla would play no sound for it
 * @param cause     what set it off
 * @param positions a sample of the blocks it broke ({@code BlockPos.asLong})
 * @param states    each one's block state id ({@code Block.getId}), in the same order
 */
public record BlastPayload(Vec3 center, float radius, boolean silent, Cause cause, long[] positions, int[] states) implements CustomPacketPayload {
    public static final Type<BlastPayload> TYPE = new Type<>(ExplosionsReimagined.id("blast"));
    public static final StreamCodec<FriendlyByteBuf, BlastPayload> CODEC = StreamCodec.ofMember(BlastPayload::write, BlastPayload::read);
    /** At most this many blocks in one payload. */
    public static final int MAX_BLOCKS = 64;

    private void write(FriendlyByteBuf buffer) {
        buffer.writeDouble(this.center.x);
        buffer.writeDouble(this.center.y);
        buffer.writeDouble(this.center.z);
        buffer.writeFloat(this.radius);
        buffer.writeBoolean(this.silent);
        this.cause.write(buffer);
        buffer.writeVarInt(this.positions.length);
        for (int i = 0; i < this.positions.length; i++) {
            buffer.writeLong(this.positions[i]);
            buffer.writeVarInt(this.states[i]);
        }
    }

    private static BlastPayload read(FriendlyByteBuf buffer) {
        Vec3 center = new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble());
        float radius = buffer.readFloat();
        boolean silent = buffer.readBoolean();
        Cause cause = Cause.read(buffer);
        int count = buffer.readVarInt();
        if (count < 0 || count > MAX_BLOCKS) {
            throw new IllegalArgumentException("Blast with " + count + " blocks");
        }
        long[] positions = new long[count];
        int[] states = new int[count];
        for (int i = 0; i < count; i++) {
            positions[i] = buffer.readLong();
            states[i] = buffer.readVarInt();
        }
        return new BlastPayload(center, radius, silent, cause, positions, states);
    }

    @Override
    public Type<BlastPayload> type() {
        return TYPE;
    }
}
