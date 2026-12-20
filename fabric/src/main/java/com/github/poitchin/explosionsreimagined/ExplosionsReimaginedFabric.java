package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.blast.BlastRules;
import com.github.poitchin.explosionsreimagined.network.BlastNetwork;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** Both sides: the game rules, and the payload from the server to clients with the mod. */
public class ExplosionsReimaginedFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        BlastRules.register((id, rule) -> Registry.register(BuiltInRegistries.GAME_RULE, id, rule));
        PayloadTypeRegistry.clientboundPlay().register(BlastPayload.TYPE, BlastPayload.CODEC);
        BlastNetwork.setPlatform(new BlastNetwork.Platform() {
            @Override
            public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
                return ServerPlayNetworking.canSend(player, type);
            }

            @Override
            public void send(ServerPlayer player, CustomPacketPayload payload) {
                ServerPlayNetworking.send(player, payload);
            }
        });
    }
}
