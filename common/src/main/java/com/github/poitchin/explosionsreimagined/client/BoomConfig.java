package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

/** This client's settings, in {@code config/explosions_reimagined.json}. Written with the defaults the first time. */
public final class BoomConfig {
    /** The sliders' far end: twice the usual. */
    static final float MOST = 2.0F;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static BoomConfig current = new BoomConfig();
    private static boolean loaded;

    /** Off: vanilla's own explosion effects. */
    public boolean enabled = true;
    /** 0 (off) to 2. Also scaled by the game's Damage Tilt setting. */
    public float cameraShake = 1.0F;
    /** The flash of light. Also off when the game's Hide Lightning Flashes is on. */
    public boolean flash = true;
    /** The shell of misty air racing outward. */
    public boolean shockwave = true;
    /** The cloud that rises from huge explosions or dozens of TNT going off together. */
    public boolean mushroomClouds = true;
    /** Charred soot and cooling embers left on surfaces just after a blast, fading over time. */
    public boolean scorchedGround = true;
    /** How much fire, smoke and dust, 0 to 2. Also scaled by the game's Particles setting. */
    public float smoke = 1.0F;
    /** How many pieces of broken blocks, 0 to 2. Also scaled by the game's Particles setting. */
    public float debris = 1.0F;
    /** Sound takes time to arrive. Off: heard at once, wherever it is. */
    public boolean delayedSound = true;

    /** Read on first use: when the mod starts up on NeoForge, there is no game (and no folder to look in) yet. */
    public static BoomConfig get() {
        if (!loaded) {
            loaded = true;
            load();
        }
        return current;
    }

    private static void load() {
        Path file = file();
        try {
            if (Files.exists(file)) {
                BoomConfig read = GSON.fromJson(Files.readString(file), BoomConfig.class);
                if (read != null) {
                    read.clamp();
                    current = read;
                }
            } else {
                current.save();
            }
        } catch (IOException | JsonParseException e) {
            ExplosionsReimagined.LOG.warn("Could not read {}; using the default settings", file, e);
        }
    }

    private static Path file() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("explosions_reimagined.json");
    }

    void save() {
        Path file = file();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(this) + "\n");
        } catch (IOException e) {
            ExplosionsReimagined.LOG.warn("Could not save {}", file, e);
        }
    }

    BoomConfig copy() {
        BoomConfig copy = new BoomConfig();
        copy.set(this);
        return copy;
    }

    /** Takes over every setting of another. */
    void set(BoomConfig other) {
        this.enabled = other.enabled;
        this.cameraShake = other.cameraShake;
        this.flash = other.flash;
        this.shockwave = other.shockwave;
        this.mushroomClouds = other.mushroomClouds;
        this.scorchedGround = other.scorchedGround;
        this.smoke = other.smoke;
        this.debris = other.debris;
        this.delayedSound = other.delayedSound;
    }

    private void clamp() {
        this.cameraShake = clamp(this.cameraShake);
        this.smoke = clamp(this.smoke);
        this.debris = clamp(this.debris);
    }

    private static float clamp(float value) {
        return Float.isFinite(value) ? Math.clamp(value, 0.0F, MOST) : 1.0F;
    }

    /** The share of particles the game's own Particles setting allows. */
    static float particleShare(Minecraft minecraft) {
        return switch (minecraft.options.particles().get()) {
            case ALL -> 1.0F;
            case DECREASED -> 0.5F;
            case MINIMAL -> 0.2F;
        };
    }
}
