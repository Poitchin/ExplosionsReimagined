package com.github.poitchin.explosionsreimagined.network;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/** Sending payloads to players, through whichever loader is running (each sets the platform at start-up). */
public final class BlastNetwork {
    /** What each loader provides. */
    public interface Platform {
        /** Whether this player's client has the mod and can receive the payload. */
        boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type);

        void send(ServerPlayer player, CustomPacketPayload payload);
    }

    private static @Nullable Platform platform;

    private BlastNetwork() {
    }

    public static @Nullable Platform getPlatform() {
        return platform;
    }

    public static void setPlatform(Platform loaderPlatform) {
        platform = loaderPlatform;
    }

    /** Sends the payload if the player can receive it; sends nothing if they can't. */
    public static void send(ServerPlayer player, CustomPacketPayload payload) {
        Platform current = platform;
        if (current != null && current.canSend(player, payload.type())) {
            current.send(player, payload);
        }
    }
}
