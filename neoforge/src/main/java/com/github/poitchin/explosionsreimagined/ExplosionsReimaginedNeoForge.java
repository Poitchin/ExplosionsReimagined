package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.blast.BlastRules;
import com.github.poitchin.explosionsreimagined.network.BlastNetwork;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Both sides: the game rules, and the payload from the server to clients with the mod (optional, so vanilla clients still connect). */
@Mod(ExplosionsReimagined.MOD_ID)
public class ExplosionsReimaginedNeoForge {
    public ExplosionsReimaginedNeoForge(IEventBus modBus) {
        modBus.addListener(RegisterPayloadHandlersEvent.class,
            event -> event.registrar("1").optional().playToClient(BlastPayload.TYPE, BlastPayload.CODEC));
        modBus.addListener(RegisterEvent.class,
            event -> event.register(Registries.GAME_RULE, registry -> BlastRules.register(registry::register)));
        BlastNetwork.setPlatform(new BlastNetwork.Platform() {
            @Override
            public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
                return player.connection.hasChannel(type.id());
            }

            @Override
            public void send(ServerPlayer player, CustomPacketPayload payload) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        });
    }
}
