package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.BlastServer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * What a blast sounds like from where you stand. The sound, and the jolt with it, arrive late: you see a far blast
 * before you hear it. Near, a sharp crack over a deep body and thump; farther, the crack goes first, then the body,
 * until only a low rumble is left. Walls in between take off most of the crack.
 */
public final class BoomAudio {
    /** In blocks per second: slower than real sound, as distances in the game are shorter than they feel. */
    private static final double SPEED_OF_SOUND = 200.0;
    /**
     * In a run of blasts, the least ticks between two of each part. The game can play only so many sounds at once, and
     * the long deep ones pile up fastest; the ear hears one continuous roar either way.
     */
    private static final int CRACK_GAP = 2;
    private static final int BODY_GAP = 4;
    private static final int DEEP_GAP = 12;
    private static final int MAX_WAITING = 64;

    private static final Identifier CRACK = ExplosionsReimagined.id("blast.crack");
    private static final Identifier BODY = ExplosionsReimagined.id("blast.body");
    private static final Identifier THUMP = ExplosionsReimagined.id("blast.thump");
    private static final Identifier RUMBLE = ExplosionsReimagined.id("blast.rumble");
    private static final Identifier BUBBLES = ExplosionsReimagined.id("blast.bubbles");
    private static final Identifier SPLASH = ExplosionsReimagined.id("blast.splash");
    private static final Identifier SPRAY = ExplosionsReimagined.id("blast.spray");
    private static final Identifier HISS = ExplosionsReimagined.id("blast.hiss");
    private static final int MAX_LATER = 32;
    /** In a run of blasts under water, the least ticks between two splashes. */
    private static final int SPLASH_GAP = 4;
    private static int lastSplash = -SPLASH_GAP;

    /** A delayed sound (surface splash/spray/hiss, or rolling rumble echo), to play from a place at a time. */
    private record Later(Identifier sound, Vec3 at, float volume, float pitch, int when, boolean surface) {
    }

    private static final List<Later> LATER = new ArrayList<>();

    /** @param wet how much of it went off under water, 0..1 */
    private record Waiting(Vec3 center, float radius, boolean silent, BlastProfile profile, boolean surge, int when, float wet) {
    }

    /** How loud each part of a blast is, 0..1, and how far down the pitch has gone. */
    public record Mix(float crack, float body, float thump, float rumble, float pitch) {
        /**
         * @param heard  0 next to the blast, 1 as far as it can be heard
         * @param wet    how much of the blast was under water, 0..1
         * @param inWater whether the ear is under water
         */
        public static Mix at(double heard, boolean muffled, float wet, boolean inWater) {
            float far = (float) Math.clamp(heard, 0.0, 1.0);
            float crack = Math.clamp(1.0F - far / 0.30F, 0.0F, 1.0F);
            float body = Math.clamp(1.15F - far / 0.62F, 0.0F, 1.0F);
            float thump = Math.clamp(1.0F - far / 0.22F, 0.0F, 1.0F);
            // Comes in as the rest goes, then fades to nothing at the edge.
            float rumble = Math.clamp(far / 0.18F, 0.0F, 1.0F) * 0.85F * (float) Math.pow(1.0F - far, 1.3);
            float pitch = Mth.lerp(far, 1.0F, 0.72F);
            if (muffled) {
                crack *= 0.2F;
                body *= 0.75F;
                pitch *= 0.86F;
            }
            // Through the surface little gets across but the deep thump; from water to water it is all body and thump.
            float[] dry = inWater ? IN_WATER_FROM_AIR : IN_AIR;
            float[] under = inWater ? IN_WATER_FROM_WATER : IN_AIR_FROM_WATER;
            crack *= Mth.lerp(wet, dry[0], under[0]);
            body *= Mth.lerp(wet, dry[1], under[1]);
            thump = Math.min(thump * Mth.lerp(wet, dry[2], under[2]), 1.0F);
            rumble *= Mth.lerp(wet, dry[3], under[3]);
            pitch *= Mth.lerp(wet, dry[4], under[4]);
            return new Mix(crack, body, thump, rumble, pitch);
        }

        /** What each part keeps, by where the blast and the ear are: crack, body, thump, rumble, pitch. */
        private static final float[] IN_AIR = {1.0F, 1.0F, 1.0F, 1.0F, 1.0F};
        private static final float[] IN_AIR_FROM_WATER = {0.1F, 0.5F, 1.0F, 0.7F, 0.8F};
        private static final float[] IN_WATER_FROM_WATER = {0.35F, 1.0F, 1.3F, 0.5F, 0.75F};
        private static final float[] IN_WATER_FROM_AIR = {0.0F, 0.4F, 0.6F, 0.5F, 0.7F};
    }

    private static final List<Waiting> WAITING = new ArrayList<>();
    private static int clock;
    private static int nextCrack;
    private static int nextBody;
    private static int nextThump;
    private static int nextRumble;

    private BoomAudio() {
    }

    static void clear() {
        WAITING.clear();
        LATER.clear();
        nextCrack = clock;
        nextBody = clock;
        nextThump = clock;
        nextRumble = clock;
        lastSplash = clock - SPLASH_GAP;
    }

    /** Ticks until a blast this many blocks away is heard. */
    public static int delayTicks(double distance) {
        return (int) Math.round(distance / SPEED_OF_SOUND * 20.0);
    }

    static void schedule(Minecraft minecraft, Boom boom) {
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(boom.center());
        if (distance > BlastServer.range(boom.radius()) || WAITING.size() >= MAX_WAITING) {
            return;
        }
        await(minecraft, boom.center(), distance, boom.radius(), boom.silent(), boom.profile(), false, boom.water());
    }

    private static void await(Minecraft minecraft, Vec3 center, double distance, float radius, boolean silent, BlastProfile profile, boolean surge,
        @Nullable Water water) {
        // Water carries it about four times as fast, to an ear in the water too.
        float wet = Water.wet(water);
        boolean through = Chain.isSubmerged(wet) && minecraft.gameRenderer.mainCamera().getFluidInCamera() == FogType.WATER;
        WAITING.add(new Waiting(center, radius, silent, profile, surge, clock + delay(through ? distance / 4.0 : distance), wet));
    }

    /** As {@link #delayTicks}, or 0 if sounds aren't to be late. */
    private static int delay(double distance) {
        return BoomConfig.get().delayedSound ? delayTicks(distance) : 0;
    }

    /** A chain of explosions has grown to this size: heard over the blasts it is made of. */
    static boolean surge(Minecraft minecraft, Vec3 center, float size, boolean silent, BlastProfile profile, @Nullable Water water) {
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(center);
        if (distance <= BlastServer.range(size)) {
            await(minecraft, center, distance, size, silent, profile, true, water);
            return true;
        }
        return false;
    }

    /**
     * The water a blast threw up: a heavy splash as the plume breaks out, the spray raining back after, and a hiss if the
     * blast was hot. Only heard near, and from where it happens.
     *
     * @param power      how hard it broke the surface, 0..1
     * @param after      ticks until the plume or boil, before the sound has travelled
     * @param sprayAfter ticks after {@code after} when the plume rains back down; 0 for a deep boil with no plume
     * @param hiss       how loud its fire hisses on the water, 0..1
     */
    static void splash(Minecraft minecraft, Vec3 at, float radius, float power, int after, int sprayAfter, float hiss) {
        if (power <= 0.02F || LATER.size() + 3 > MAX_LATER || clock - lastSplash < SPLASH_GAP) {
            return;
        }
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(at);
        float near = splashNear(distance, radius);
        if (near <= 0.0F) {
            return;
        }
        lastSplash = clock;
        int when = clock + after + delay(distance);
        float pitch = splashPitch(radius);
        float volume = Math.min(power * 1.4F, 1.0F) * near;
        LATER.add(new Later(SPLASH, at, volume, pitch, when, true));
        if (sprayAfter > 0) {
            LATER.add(new Later(SPRAY, at, volume * 0.8F, pitch, when + sprayAfter, true));
        }
        if (hiss > 0.0F) {
            LATER.add(new Later(HISS, at, Math.min(volume * 1.5F, 1.0F) * hiss, pitch, when + 2, true));
        }
    }

    /** The spray of a collapsing {@link WaterColumn} raining back onto the water. */
    static void spray(Minecraft minecraft, Vec3 at, float radius, float power) {
        if (power <= 0.02F || LATER.size() >= MAX_LATER) {
            return;
        }
        double distance = minecraft.gameRenderer.mainCamera().position().distanceTo(at);
        float near = splashNear(distance, radius);
        if (near <= 0.0F) {
            return;
        }
        float volume = Math.min(power * 1.4F, 1.0F) * near * 0.8F;
        LATER.add(new Later(SPRAY, at, volume, splashPitch(radius), clock + delay(distance), true));
    }

    /** How much of the water's sound is left at this distance, 0..1. */
    private static float splashNear(double distance, float radius) {
        return (float) Math.clamp(1.0 - distance / (40.0 + radius * 10.0), 0.0, 1.0);
    }

    private static float splashPitch(float radius) {
        return (float) Math.clamp(Math.pow(4.0 / radius, 0.25), 0.7, 1.3);
    }

    static void tick(Minecraft minecraft) {
        if (!LATER.isEmpty()) {
            Vec3 ear = minecraft.gameRenderer.mainCamera().position();
            // Little of a surface splash gets down to an ear in the water.
            float under = minecraft.gameRenderer.mainCamera().getFluidInCamera() == FogType.WATER ? 0.35F : 1.0F;
            RandomSource random = minecraft.level.getRandom();
            for (Iterator<Later> it = LATER.iterator(); it.hasNext(); ) {
                Later later = it.next();
                if (later.when <= clock) {
                    it.remove();
                    float scale = later.surface ? under : 1.0F;
                    play(minecraft, random, later.sound, later.volume * scale, later.pitch * (0.92F + random.nextFloat() * 0.16F), ear, later.at,
                        ear.distanceTo(later.at));
                }
            }
        }
        if (!WAITING.isEmpty()) {
            Vec3 ear = minecraft.gameRenderer.mainCamera().position();
            List<Waiting> arrived = new ArrayList<>();
            for (Waiting blast : WAITING) {
                if (blast.when <= clock) {
                    arrived.add(blast);
                }
            }
            WAITING.removeAll(arrived);
            // Loudest first, as the first is the one heard.
            arrived.sort(Comparator.comparingDouble(blast -> ear.distanceTo(blast.center) / blast.radius));
            for (Waiting blast : arrived) {
                arrive(minecraft, ear, blast);
            }
        }
        clock++;
    }

    private static void arrive(Minecraft minecraft, Vec3 ear, Waiting blast) {
        double distance = ear.distanceTo(blast.center);
        // In a chain the surges do the shaking, or it would be at its hardest from start to end.
        Chain chain = Chain.at(blast.center, Chain.isSubmerged(blast.wet));
        float share = !blast.surge && chain.dwarfs(blast.radius) ? 0.45F : 1.0F;
        boolean inWater = minecraft.gameRenderer.mainCamera().getFluidInCamera() == FogType.WATER;
        CameraShake.jolt(Math.min(CameraShake.strength(blast.radius, distance / waterReach(blast.wet, inWater)) * blast.profile.shake() * share
            * waterShake(blast.wet, inWater), 1.0F), blast.radius);
        if (blast.silent) {
            return;
        }
        boolean wantCrack = blast.surge || clock >= nextCrack;
        boolean wantBody = blast.surge || clock >= nextBody;
        boolean wantThump = blast.surge || clock >= nextThump;
        boolean wantRumble = blast.surge || clock >= nextRumble;
        if (!wantCrack && !wantBody && !wantThump && !wantRumble) {
            return;
        }
        // From a little above the blast, so the lip of its own crater or a tuft of grass doesn't count as a wall.
        HitResult wall = minecraft.level.clip(new ClipContext(ear, blast.center.add(0.0, 1.5, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
            minecraft.player));
        boolean muffled = wall.getType() != HitResult.Type.MISS && wall.getLocation().distanceTo(blast.center) > blast.radius;
        double heard = distance / BlastServer.range(blast.radius);
        Mix mix = Mix.at(heard, muffled, blast.wet, inWater);
        RandomSource random = minecraft.level.getRandom();
        BlastProfile.Sound sound = blast.profile.sound();
        // Bigger blasts are deeper, smaller ones sharper.
        float size = (float) Math.clamp(Math.pow(4.0 / blast.radius, 0.3), blast.surge ? 0.55 : 0.7, 1.35);
        float pitch = mix.pitch * size * sound.pitch() * (0.94F + random.nextFloat() * 0.12F);
        if (wantCrack && play(minecraft, random, CRACK, mix.crack * sound.crack(), pitch, ear, blast.center, distance)) {
            nextCrack = clock + CRACK_GAP;
        }
        if (wantBody) {
            boolean played = play(minecraft, random, BODY, mix.body * sound.body(), pitch, ear, blast.center, distance);
            if (sound.accent().isPresent()) {
                BlastProfile.Accent accent = sound.accent().get();
                played |= play(minecraft, random, accent.sound(), mix.body * accent.volume(), mix.pitch * accent.pitch(), ear, blast.center, distance);
            }
            if (blast.wet > 0.3F) {
                // The gas boiling up after it: only near, and loudest with the ear in the water too.
                float near = (float) Math.clamp(1.0 - heard / 0.25, 0.0, 1.0);
                played |= play(minecraft, random, BUBBLES, blast.wet * near * (inWater ? 1.0F : 0.6F), pitch * 0.9F, ear, blast.center, distance);
            }
            if (played) {
                nextBody = clock + BODY_GAP;
            }
        }
        if (wantThump && play(minecraft, random, THUMP, mix.thump * sound.thump(), pitch, ear, blast.center, distance)) {
            nextThump = clock + DEEP_GAP;
        }
        float rumble = mix.rumble * sound.rumble();
        // Fades in on the way up to a huge blast, rather than starting there.
        float near = blast.surge ? 1.0F : chain.nearBigIn(blast.radius);
        if (near > 0.0F) {
            float big = Math.clamp((blast.radius - Chain.BIG) / (Chain.MAX_SIZE - Chain.BIG), 0.0F, 1.0F);
            float wetRumble = inWater ? 0.5F : Mth.lerp(blast.wet, 1.0F, 0.7F);
            float nearFade = (float) Math.pow(1.0 - Math.clamp(heard, 0.0, 1.0), 1.25);
            // Huge blasts carry deep rolling thunder even up close, plus a trailing rumble echo that grows with power.
            rumble = Math.max(rumble, near * (0.28F + 0.42F * big) * nearFade * wetRumble * sound.rumble());
            if (blast.surge && blast.radius >= 16.0F && LATER.size() < MAX_LATER) {
                float echoVol = (0.30F + 0.45F * big) * nearFade * wetRumble * sound.rumble();
                if (echoVol >= 0.02F) {
                    int echoDelay = 10 + Math.round(big * 10.0F);
                    LATER.add(new Later(RUMBLE, blast.center, echoVol, Math.max(pitch * 0.85F, 0.5F), clock + echoDelay, false));
                }
            }
        }
        if (wantRumble && play(minecraft, random, RUMBLE, rumble, pitch, ear, blast.center, distance)) {
            nextRumble = clock + DEEP_GAP;
        }
    }

    /** How much harder a blast is felt: water to water carries the jolt, the surface between blast and player damps it. */
    public static float waterShake(float wet, boolean inWater) {
        return inWater ? Mth.lerp(wet, 0.6F, 1.6F) : Mth.lerp(wet, 1.0F, 0.6F);
    }

    /** And how much further away it is felt. */
    public static float waterReach(float wet, boolean inWater) {
        return inWater ? Mth.lerp(wet, 1.0F, 1.5F) : 1.0F;
    }

    /** Volume is worked out here, so the sound is placed just beside the ear, on the blast's side, and not faded again. */
    private static boolean play(Minecraft minecraft, RandomSource random, Identifier sound, float volume, float pitch, Vec3 ear, Vec3 center, double distance) {
        if (volume < 0.02F) {
            return false;
        }
        Vec3 from = ear.add(center.subtract(ear).scale(Math.min(distance, 8.0) / Math.max(distance, 0.01)));
        minecraft.getSoundManager().play(new SimpleSoundInstance(sound, SoundSource.BLOCKS, volume, Math.clamp(pitch, 0.5F, 2.0F), random, false, 0,
            SoundInstance.Attenuation.NONE, from.x, from.y, from.z, false));
        return true;
    }
}
