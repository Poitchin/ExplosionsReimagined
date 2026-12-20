package com.github.poitchin.explosionsreimagined;

import com.github.poitchin.explosionsreimagined.client.BoomConfigScreen;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** The settings button in Mod Menu's list, for players who have it; only Mod Menu loads this class. */
public final class ExplosionsReimaginedModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return BoomConfigScreen::new;
    }
}
