package com.github.poitchin.explosionsreimagined;

import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ExplosionsReimagined {
    public static final String MOD_ID = "explosions_reimagined";
    /** The client command that opens the settings. */
    public static final String COMMAND = "explosions";
    public static final Logger LOG = LoggerFactory.getLogger("Explosions Reimagined");

    private ExplosionsReimagined() {
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }
}
