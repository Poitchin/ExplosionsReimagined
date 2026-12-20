package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** The {@link BlastProfile profiles} in the resource packs, reloaded with them (F3+T). */
public final class BlastProfiles extends SimpleJsonResourceReloadListener<BlastProfile> {
    public static final Identifier ID = ExplosionsReimagined.id("blast_profiles");

    /** Closest fit first. */
    private static volatile List<BlastProfile> profiles = List.of();

    public BlastProfiles() {
        super(BlastProfile.CODEC, FileToIdConverter.json("blast_profiles"));
    }

    @Override
    protected void apply(Map<Identifier, BlastProfile> loaded, ResourceManager manager, ProfilerFiller profiler) {
        profiles = sorted(loaded);
        Sprites.forget();
        Debris.clear();
        ExplosionsReimagined.LOG.info("Loaded {} blast profiles", loaded.size());
    }

    static List<BlastProfile> sorted(Map<Identifier, BlastProfile> loaded) {
        return loaded.entrySet().stream()
            .sorted(Comparator.<Map.Entry<Identifier, BlastProfile>>comparingInt(e -> -e.getValue().when().closeness()).thenComparing(Map.Entry::getKey))
            .map(Map.Entry::getValue).toList();
    }

    static BlastProfile find(Cause cause) {
        return find(profiles, cause);
    }

    /** The one that asks for the most and gets it. Between equals, the first by name. */
    static BlastProfile find(List<BlastProfile> sorted, Cause cause) {
        for (BlastProfile profile : sorted) {
            if (profile.when().fits(cause)) {
                return profile;
            }
        }
        return BlastProfile.USUAL;
    }

    /** On a server without the mod nobody says what exploded, but it may still be there to see. Creepers are; TNT has just gone. */
    static Cause guess(ClientLevel level, Vec3 center) {
        Entity nearest = null;
        for (Entity entity : level.getEntities((Entity) null, new AABB(center, center).inflate(1.5), e -> find(Cause.seen(e)).when().closeness() > 0)) {
            if (nearest == null || entity.distanceToSqr(center) < nearest.distanceToSqr(center)) {
                nearest = entity;
            }
        }
        return nearest == null ? Cause.UNKNOWN : Cause.seen(nearest);
    }
}
