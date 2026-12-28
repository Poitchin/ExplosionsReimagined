package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.BlastServer;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Where explosions arrive on the client. They come from two sides: vanilla's packet (near ones, from any server) and
 * ours (far ones too, and which blocks broke; only from servers with the mod). Either may come first, so the first one
 * to name an explosion starts it and the other only adds what it knows.
 */
public final class BlastClient {
    /** How long an explosion is remembered, to recognise it when the other packet names it, in ticks. */
    static final int REMEMBERED = 40;

    /**
     * Pairs vanilla's packet with our payload for the same explosion without suppressing later explosions at the same
     * coordinates. Each arrival either consumes an unmatched arrival from the other source, or records itself.
     */
    static final class Matcher {
        private record Entry(boolean fromPayload, int tick) {
        }

        private final Map<Vec3, ArrayDeque<Entry>> unmatched = new HashMap<>();

        void clear() {
            this.unmatched.clear();
        }

        void expire(int clock) {
            for (Iterator<ArrayDeque<Entry>> it = this.unmatched.values().iterator(); it.hasNext(); ) {
                ArrayDeque<Entry> entries = it.next();
                while (!entries.isEmpty() && clock - entries.peekFirst().tick > REMEMBERED) {
                    entries.removeFirst();
                }
                if (entries.isEmpty()) {
                    it.remove();
                }
            }
        }

        /**
         * @return true if this matches an earlier arrival from the opposite packet source (consuming it); false if this
         *         is a new explosion (remembering it until the other packet arrives or expires).
         */
        boolean matchOrRemember(Vec3 center, boolean fromPayload, int clock) {
            ArrayDeque<Entry> entries = this.unmatched.get(center);
            if (entries != null) {
                for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
                    if (it.next().fromPayload != fromPayload) {
                        it.remove();
                        if (entries.isEmpty()) {
                            this.unmatched.remove(center);
                        }
                        return true;
                    }
                }
            }
            this.unmatched.computeIfAbsent(center, ignored -> new ArrayDeque<>()).addLast(new Entry(fromPayload, clock));
            return false;
        }
    }

    private static final List<Boom> PENDING = new ArrayList<>();
    private static final Matcher MATCHER = new Matcher();
    private static @Nullable ClientLevel forLevel;
    private static int clock;

    private BlastClient() {
    }

    public static void init() {
        IrisCompat.init();
    }

    /** Whether this explosion's vanilla sound and particles make way for ours. */
    public static boolean replaces(ClientboundExplodePacket packet) {
        return BoomConfig.get().enabled && BlastServer.isOrdinary(packet.explosionSound()) && packet.radius() > 0.0F;
    }

    /** Vanilla's packet, on the client thread. */
    public static void onVanillaPacket(ClientboundExplodePacket packet) {
        start(packet.center(), packet.radius(), !packet.playSound(), null);
    }

    /** Our payload, on the client thread. */
    public static void onPayload(BlastPayload payload) {
        if (!BoomConfig.get().enabled || Minecraft.getInstance().level == null) {
            return;
        }
        start(payload.center(), payload.radius(), payload.silent(), payload.cause());
        Debris.launch(Minecraft.getInstance(), payload);
    }

    /** @param cause what set it off, or null if the server didn't say */
    private static void start(Vec3 center, float radius, boolean silent, @Nullable Cause cause) {
        checkLevel(Minecraft.getInstance().level);
        boolean fromPayload = cause != null;
        boolean known = MATCHER.matchOrRemember(center, fromPayload, clock);
        // Now rather than with the rest at the end of the tick: by then the creeper has gone.
        if (fromPayload ? cause.entity() == EntityTypes.CREEPER : !known) {
            CreeperParts.launch(Minecraft.getInstance(), center, radius, cause);
        }
        if (known) {
            // If vanilla's packet arrived first in the same tick, upgrade its guessed profile with the server's cause.
            if (fromPayload) {
                for (int i = PENDING.size() - 1; i >= 0; i--) {
                    Boom existing = PENDING.get(i);
                    if (existing.center().equals(center)) {
                        PENDING.set(i, existing.withProfile(BlastProfiles.find(cause), silent));
                        break;
                    }
                }
            }
            return;
        }
        // A few are enough to know the surroundings by when many go off together.
        boolean few = PENDING.size() < 16 && forLevel != null;
        Cause source = fromPayload ? cause : few ? BlastProfiles.guess(forLevel, center) : Cause.UNKNOWN;
        // Each needs its own, as it decides which chain the blast is part of.
        Water water = forLevel == null ? null : Water.at(forLevel, center, radius);
        PENDING.add(new Boom(center, radius, silent, BlastProfiles.find(source), few ? Ground.under(forLevel, center, radius, water != null) : null,
            Ground.floor(forLevel, center, radius), few ? Openness.around(forLevel, center, radius) : null, water,
            Openness.toSky(forLevel, center, radius, radius)));
    }

    public static void tick(Minecraft minecraft) {
        BoomConfigScreen.tick(minecraft);
        checkLevel(minecraft.level);
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        if (minecraft.isPaused()) {
            return;
        }
        if (!minecraft.level.tickRateManager().runsNormally()) {
            // Under /tick freeze particles stand still, and so must all that moves with them. What was heard or felt goes on.
            BoomAudio.tick(minecraft);
            CameraShake.tick();
            return;
        }
        clock++;
        MATCHER.expire(clock);
        // Advance existing flashes, shockwaves, ripples and ground-dust waves before adding new blasts so fresh ones
        // render from age 0 (full flash peak, smooth shockwave expansion) instead of skipping their first tick.
        BlastEffects.tickWaves(minecraft, minecraft.level);
        if (!PENDING.isEmpty()) {
            Chain.feed(minecraft, minecraft.level, PENDING);
            for (Boom joined : Boom.merge(PENDING)) {
                Boom boom = joined.grounded(minecraft.level);
                BlastEffects.start(minecraft, minecraft.level, boom);
                if (!boom.chain().surgedAudio()) {
                    BoomAudio.schedule(minecraft, boom);
                }
            }
            PENDING.clear();
        }
        Chain.tick();
        MushroomCloud.tickAll(minecraft);
        WaterColumn.tickAll(minecraft);
        BlastEffects.tick(minecraft, minecraft.level);
        Debris.tick(minecraft.level);
        BoomAudio.tick(minecraft);
        CameraShake.tick();
    }

    private static void checkLevel(@Nullable ClientLevel level) {
        if (level != forLevel) {
            forLevel = level;
            PENDING.clear();
            MATCHER.clear();
            Chain.clear();
            BlastEffects.clear();
            Debris.clear();
            CreeperParts.clear();
            BoomAudio.clear();
            CameraShake.clear();
            if (level == null) {
                BoomConfigScreen.cancelOpen();
            }
        }
    }
}
