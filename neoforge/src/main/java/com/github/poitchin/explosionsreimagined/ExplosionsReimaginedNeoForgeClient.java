package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.client.BlastClient;
import com.github.poitchin.explosionsreimagined.client.BlastProfiles;
import com.github.poitchin.explosionsreimagined.client.BoomConfigScreen;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = ExplosionsReimagined.MOD_ID, dist = Dist.CLIENT)
public class ExplosionsReimaginedNeoForgeClient {
    public ExplosionsReimaginedNeoForgeClient(IEventBus modBus, ModContainer container) {
        modBus.addListener(FMLClientSetupEvent.class, event -> event.enqueueWork(BlastClient::init));
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new BoomConfigScreen(parent));
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent.class, event -> event.getDispatcher().register(Commands.literal(ExplosionsReimagined.COMMAND).executes(context -> {
            BoomConfigScreen.openSoon();
            return 1;
        })));
        modBus.addListener(RegisterClientPayloadHandlersEvent.class,
            event -> event.register(BlastPayload.TYPE, (payload, context) -> BlastClient.onPayload(payload)));
        modBus.addListener(AddClientReloadListenersEvent.class, event -> event.addListener(BlastProfiles.ID, new BlastProfiles()));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> BlastClient.tick(Minecraft.getInstance()));
    }
}
