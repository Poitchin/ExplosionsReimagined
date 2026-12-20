package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.client.BlastClient;
import com.github.poitchin.explosionsreimagined.client.BlastProfiles;
import com.github.poitchin.explosionsreimagined.client.BoomConfigScreen;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.server.packs.PackType;

public class ExplosionsReimaginedFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BlastClient.init();
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(BlastProfiles.ID, new BlastProfiles());
        ClientPlayNetworking.registerGlobalReceiver(BlastPayload.TYPE, (payload, context) -> BlastClient.onPayload(payload));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> dispatcher.register(ClientCommands.literal(ExplosionsReimagined.COMMAND).executes(c -> {
            BoomConfigScreen.openSoon();
            return 1;
        })));
        ClientTickEvents.END_CLIENT_TICK.register(BlastClient::tick);
    }
}
