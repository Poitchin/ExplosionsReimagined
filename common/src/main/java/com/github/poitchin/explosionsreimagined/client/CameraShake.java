package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;

/**
 * Shakes the view when a blast reaches the player. Jolts add up to a limit and die away in about a second; the shake
 * goes with the square of what is left, so it starts hard and trails off gently. Turns the view only, never the player.
 */
public final class CameraShake {
    /** How much a full jolt dies away each tick. */
    private static final float DECAY = 0.045F;
    private static final float MAX_PITCH = Mth.DEG_TO_RAD * 3.2F;
    private static final float MAX_YAW = Mth.DEG_TO_RAD * 2.4F;
    private static final float MAX_ROLL = Mth.DEG_TO_RAD * 3.6F;

    private static float jolt;
    private static float oldJolt;
    private static float decay = DECAY;
    private static int clock;

    private CameraShake() {
    }

    static void clear() {
        jolt = 0.0F;
        oldJolt = 0.0F;
        decay = DECAY;
    }

    /** Per-tick decay for a blast of this power: TNT dies away in ~1.1s, huge blasts roll on up to ~3s. */
    static float decayFor(float radius) {
        if (radius <= 6.0F) {
            return DECAY;
        }
        return Math.max(DECAY / (1.0F + Mth.sqrt((radius - 6.0F) / 6.0F) * 0.72F), 0.015F);
    }

    /** How hard a blast of this power jolts someone this far away, 0..1. TNT is felt out to about 60 blocks. */
    public static float strength(float radius, double distance) {
        double reach = 8.0 + 13.0 * radius;
        double near = Math.clamp(1.0 - distance / reach, 0.0, 1.0);
        return (float) Math.min(Math.pow(near, 1.4) * Math.sqrt(radius / 4.0), 1.0);
    }

    static void jolt(float strength) {
        jolt(strength, 4.0F);
    }

    static void jolt(float strength, float radius) {
        if (strength <= 0.0F) {
            return;
        }
        float rate = decayFor(radius);
        decay = jolt <= 0.0F ? rate : Math.min(decay, rate);
        jolt = Math.min(Math.max(jolt, strength) + Math.min(jolt, strength) * 0.3F, 1.0F);
    }

    static void tick() {
        clock++;
        oldJolt = jolt;
        jolt = Math.max(jolt - decay, 0.0F);
        if (jolt <= 0.0F) {
            decay = DECAY;
        }
    }

    /** Turns the camera for this frame; true if it did. */
    public static boolean apply(Quaternionf rotation, float partialTick) {
        float left = Mth.lerp(partialTick, oldJolt, jolt);
        if (left <= 0.0F) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        float amount = left * left * BoomConfig.get().cameraShake * minecraft.options.damageTiltStrength().get().floatValue();
        if (amount <= 0.001F) {
            return false;
        }
        float time = clock + partialTick;
        rotation.rotateYXZ(
            MAX_YAW * amount * wobble(time, 1.0F),
            MAX_PITCH * amount * wobble(time, 2.0F),
            MAX_ROLL * amount * wobble(time, 3.0F)
        );
        return true;
    }

    /** Smooth but never repeating noticeably, about -1..1. */
    private static float wobble(float time, float which) {
        return 0.6F * (float) Math.sin(time * (1.35F + 0.17F * which) + which * 2.1F) + 0.4F * (float) Math.sin(time * (2.9F - 0.23F * which) + which * 4.7F);
    }
}
