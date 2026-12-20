package com.github.poitchin.explosionsreimagined.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.github.poitchin.explosionsreimagined.blast.Cause;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BlastPayloadTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void survivesTheTrip() {
        // The centre must come back exactly: clients match it against vanilla's packet.
        Vec3 center = new Vec3(0.1 + 0.2, 64.0625, -1.0 / 3.0);
        Cause cause = new Cause(EntityTypes.CREEPER, Blocks.RESPAWN_ANCHOR, Identifier.parse("test:bang"), true, false);
        BlastPayload sent = new BlastPayload(center, 4.0F, true, cause, new long[] {1L, -5L}, new int[] {7, 9000});
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        BlastPayload.CODEC.encode(buffer, sent);
        BlastPayload got = BlastPayload.CODEC.decode(buffer);
        assertEquals(0, buffer.readableBytes());
        assertEquals(center, got.center());
        assertEquals(4.0F, got.radius());
        assertEquals(true, got.silent());
        assertEquals(sent.cause(), got.cause());
        assertArrayEquals(sent.positions(), got.positions());
        assertArrayEquals(sent.states(), got.states());
    }

    @Test
    void unknownCauseIdsDecodeAsNull() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeNullable(Identifier.parse("other_mod:missing_entity"), (out, id) -> out.writeIdentifier(id));
        buffer.writeNullable(Identifier.parse("other_mod:missing_block"), (out, id) -> out.writeIdentifier(id));
        buffer.writeNullable(Identifier.parse("other_mod:nuke"), (out, id) -> out.writeIdentifier(id));
        buffer.writeBoolean(false);
        buffer.writeBoolean(true);
        Cause cause = Cause.read(buffer);
        assertNull(cause.entity());
        assertNull(cause.block());
        assertEquals(Identifier.parse("other_mod:nuke"), cause.damage());
        assertEquals(true, cause.fire());
    }

    @Test
    void refusesTooManyBlocks() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        int many = BlastPayload.MAX_BLOCKS + 1;
        BlastPayload.CODEC.encode(buffer, new BlastPayload(Vec3.ZERO, 4.0F, false, Cause.UNKNOWN, new long[many], new int[many]));
        assertThrows(IllegalArgumentException.class, () -> BlastPayload.CODEC.decode(buffer));
    }

    @Test
    void blockCauseStaysOnItsOwnThread() throws InterruptedException {
        Cause[] seenFromOther = new Cause[1];
        Cause.byBlock(Blocks.RESPAWN_ANCHOR, () -> {
            assertEquals(Blocks.RESPAWN_ANCHOR, Cause.of(null, null, true).block());
            Thread other = new Thread(() -> seenFromOther[0] = Cause.of(null, null, true));
            other.start();
            try {
                other.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        });
        assertNull(seenFromOther[0].block());
        assertNull(Cause.of(null, null, false).block());
    }
}
