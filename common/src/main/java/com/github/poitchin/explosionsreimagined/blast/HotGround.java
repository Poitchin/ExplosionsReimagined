package com.github.poitchin.explosionsreimagined.blast;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jspecify.annotations.Nullable;

/**
 * Craters that burn whoever stands in them while their embers glow, as magma blocks do, if {@link BlastRules#HOT_CRATERS}
 * is on. The embers themselves are up to each client, so this goes by the same {@link Heat} as those, and stops a little
 * sooner: ground that hurts always glows.
 */
public final class HotGround {
    /** In each world. Past this the oldest cools at once. */
    private static final int MAX_ZONES = 24;
    /** How often to look who stands there, in ticks. Being hurt keeps anyone safe for 10, as on magma. */
    private static final int BURN_INTERVAL = 5;
    /** How often to look for ground that was dug up, built over or got wet. */
    private static final int LOOK_INTERVAL = 10;
    /** Embers lie in veins, and hardly any of them are as hot as the ground could be: this share is what to count on. */
    private static final float SURELY = 0.8F;
    private static final float MARGIN = 0.1F;

    private static final Map<ServerLevel, List<Zone>> ZONES = new WeakHashMap<>();

    private static final class Zone {
        Vec3 center;
        float radius;
        float reach;
        Heat heat;
        float age;
        int ticks;
        /** The blocks that lay bare when the ground had settled. Until then all do that are bare now. */
        @Nullable LongOpenHashSet bare;

        Zone(Vec3 center, float radius, Heat heat) {
            this.center = center;
            this.radius = radius;
            this.reach = Heat.reach(radius);
            this.heat = heat;
        }

        boolean cold() {
            return !HotGround.hot(this.heat, this.radius, this.age, 0.0F);
        }

        boolean hot(BlockPos pos) {
            return this.hot(pos.getX(), pos.getY(), pos.getZ(), this.heat.coldest(this.age, this.radius));
        }

        boolean hot(int x, int y, int z, float coldest) {
            double distance = Heat.distance(this.center, x + 0.5, y + 1.0, z + 0.5);
            return HotGround.hot(coldest, (float) (distance / this.reach));
        }
    }

    private HotGround() {
    }

    /** Whether ground at this share of a blast's reach from its middle still burns: from its rim inwards, it cools. */
    public static boolean hot(Heat heat, float radius, float age, float share) {
        return hot(heat.coldest(age, radius), share);
    }

    private static boolean hot(float coldest, float share) {
        return Heat.at(share) * SURELY - MARGIN > coldest;
    }

    /** After an explosion. */
    public static void add(ServerLevel level, Vec3 center, float power, Cause cause) {
        if (power <= 0.25F || !level.getGameRules().get(BlastRules.HOT_CRATERS)
            || level.getFluidState(BlockPos.containing(center)).is(FluidTags.WATER)) {
            return;
        }
        float radius = Math.min(power, Heat.MAX_RADIUS);
        Heat heat = Heat.of(cause);
        List<Zone> zones = ZONES.computeIfAbsent(level, at -> new ArrayList<>());
        // As the marks clients see do, so that both stay as big and as old.
        Zone target = null;
        for (Zone zone : zones) {
            double near = Heat.mergeReach(zone.radius, radius);
            if (zone.age < Heat.MERGE_WINDOW && zone.center.distanceToSqr(center) < near * near) {
                double before = Math.pow(zone.radius, 3.0);
                double all = before + Math.pow(radius, 3.0);
                zone.center = zone.center.lerp(center, 1.0 - before / all);
                zone.radius = Math.min((float) Math.cbrt(all), Heat.MAX_RADIUS);
                zone.reach = Heat.reach(zone.radius);
                zone.heat = Heat.hotter(zone.heat, heat);
                zone.age = 0.0F;
                zone.bare = null;
                target = zone;
                break;
            }
        }
        if (target != null) {
            boolean absorbed;
            do {
                absorbed = false;
                for (Iterator<Zone> it = zones.iterator(); it.hasNext(); ) {
                    Zone other = it.next();
                    if (other == target || other.age >= Heat.MERGE_WINDOW) {
                        continue;
                    }
                    double near = Heat.mergeReach(target.radius, other.radius);
                    if (target.center.distanceToSqr(other.center) < near * near) {
                        double before = Math.pow(target.radius, 3.0);
                        double all = before + Math.pow(other.radius, 3.0);
                        target.center = target.center.lerp(other.center, 1.0 - before / all);
                        target.radius = Math.min((float) Math.cbrt(all), Heat.MAX_RADIUS);
                        target.reach = Heat.reach(target.radius);
                        target.heat = Heat.hotter(target.heat, other.heat);
                        target.bare = null;
                        it.remove();
                        absorbed = true;
                    }
                }
            } while (absorbed);
            return;
        }
        if (zones.size() >= MAX_ZONES) {
            zones.removeFirst();
        }
        zones.add(new Zone(center, radius, heat));
    }

    /** Each tick of a world whose time isn't stopped. */
    public static void tick(ServerLevel level) {
        List<Zone> zones = ZONES.get(level);
        if (zones == null) {
            return;
        }
        if (!level.getGameRules().get(BlastRules.HOT_CRATERS)) {
            ZONES.remove(level);
            return;
        }
        for (Iterator<Zone> it = zones.iterator(); it.hasNext(); ) {
            Zone zone = it.next();
            BlockPos middle = BlockPos.containing(zone.center);
            zone.ticks++;
            // Rain cools it faster, as it does the embers.
            zone.age += level.isRainingAt(middle.above()) ? 3.0F : 1.0F;
            if (zone.cold() || !level.isLoaded(middle)) {
                it.remove();
                continue;
            }
            if (zone.bare == null) {
                if (zone.age >= Heat.SETTLED) {
                    zone.bare = bare(level, zone);
                }
            } else if (zone.ticks % LOOK_INTERVAL == 0) {
                float coldest = zone.heat.coldest(zone.age, zone.radius);
                BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                for (LongIterator positions = zone.bare.iterator(); positions.hasNext(); ) {
                    pos.set(positions.nextLong());
                    if (!zone.hot(pos.getX(), pos.getY(), pos.getZ(), coldest) || !isBare(level, pos)) {
                        positions.remove();
                    }
                }
            }
        }
        // Apart from the rest, as someone's death can set off the next blast.
        for (Zone zone : List.copyOf(zones)) {
            if (zone.ticks % BURN_INTERVAL == 0) {
                burn(level, zone);
            }
        }
        if (zones.isEmpty()) {
            ZONES.remove(level);
        }
    }

    private static void burn(ServerLevel level, Zone zone) {
        double reach = zone.reach * 0.64 + 1.0;
        AABB around = new AABB(zone.center, zone.center).inflate(reach);
        float coldest = zone.heat.coldest(zone.age, zone.radius);
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, around, EntitySelector.NO_SPECTATORS)) {
            // Who sneaks is safe, as on magma.
            if (!entity.onGround() || entity.isSteppingCarefully()) {
                continue;
            }
            BlockPos on = entity.getOnPosLegacy();
            if (zone.hot(on.getX(), on.getY(), on.getZ(), coldest)
                && (zone.bare == null ? isBare(level, on) : zone.bare.contains(on.asLong()))
                && inSight(level, zone.center, on)) {
                entity.hurt(level.damageSources().hotFloor(), 1.0F);
            }
        }
    }

    private static LongOpenHashSet bare(ServerLevel level, Zone zone) {
        LongOpenHashSet found = new LongOpenHashSet();
        float coldest = zone.heat.coldest(zone.age, zone.radius);
        if (!hot(coldest, 0.0F)) {
            return found;
        }
        double maxDist = zone.reach * 0.64;
        double maxDistSq = maxDist * maxDist;
        int span = Mth.ceil(maxDist);
        BlockPos middle = BlockPos.containing(zone.center);
        int minX = middle.getX() - span;
        int maxX = middle.getX() + span;
        int minY = Math.max(level.getMinY(), middle.getY() - span - 1);
        int maxY = Math.min(level.getMaxY(), middle.getY() + span);
        int minZ = middle.getZ() - span;
        int maxZ = middle.getZ() + span;
        if (maxY < minY) {
            return found;
        }
        int minCX = SectionPos.blockToSectionCoord(minX);
        int maxCX = SectionPos.blockToSectionCoord(maxX);
        int minCZ = SectionPos.blockToSectionCoord(minZ);
        int maxCZ = SectionPos.blockToSectionCoord(maxZ);
        int sectionCount = level.getSectionsCount();
        for (int cx = minCX; cx <= maxCX; cx++) {
            int x0 = Math.max(minX, SectionPos.sectionToBlockCoord(cx));
            int x1 = Math.min(maxX, SectionPos.sectionToBlockCoord(cx, 15));
            for (int cz = minCZ; cz <= maxCZ; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                int z0 = Math.max(minZ, SectionPos.sectionToBlockCoord(cz));
                int z1 = Math.min(maxZ, SectionPos.sectionToBlockCoord(cz, 15));
                LevelChunkSection[] sections = chunk.getSections();
                for (int bx = x0; bx <= x1; bx++) {
                    double dx = bx + 0.5 - zone.center.x;
                    double dxSq = dx * dx;
                    if (dxSq >= maxDistSq) {
                        continue;
                    }
                    for (int bz = z0; bz <= z1; bz++) {
                        double dz = bz + 0.5 - zone.center.z;
                        double xzSq = dxSq + dz * dz;
                        if (xzSq >= maxDistSq) {
                            continue;
                        }
                        for (int by = minY; by <= maxY; by++) {
                            int secIdx = chunk.getSectionIndexFromSectionY(by >> 4);
                            LevelChunkSection section = sections[secIdx];
                            if (section.hasOnlyAir()) {
                                by |= 15;
                                continue;
                            }
                            double dy = (by + 1.0 - zone.center.y) * 1.05;
                            double distSq = xzSq + dy * dy;
                            if (distSq >= maxDistSq || !hot(coldest, (float) (Math.sqrt(distSq) / zone.reach))) {
                                continue;
                            }
                            int lx = bx & 15;
                            int ly = by & 15;
                            int lz = bz & 15;
                            BlockState state = section.getBlockState(lx, ly, lz);
                            if (!state.canOcclude() || !state.getFluidState().isEmpty()) {
                                continue;
                            }
                            BlockState above;
                            if (ly < 15) {
                                above = section.getBlockState(lx, ly + 1, lz);
                            } else if (secIdx + 1 < sectionCount) {
                                LevelChunkSection up = sections[secIdx + 1];
                                above = up.hasOnlyAir() ? null : up.getBlockState(lx, 0, lz);
                            } else {
                                above = null;
                            }
                            if (above == null || (!above.isSolidRender() && above.getFluidState().isEmpty())) {
                                found.add(BlockPos.asLong(bx, by, bz));
                            }
                        }
                    }
                }
            }
        }
        return found;
    }

    /** Whether embers can lie on top of a block: one that isn't glass, leaves or a plant, with no other on it, and dry. */
    private static boolean isBare(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        BlockState above = level.getBlockState(pos.above());
        return state.canOcclude() && state.getFluidState().isEmpty() && !above.isSolidRender() && above.getFluidState().isEmpty();
    }

    /** Whether the blast could get at the top of a block, from where it went off or from its fireball just above that. */
    private static boolean inSight(ServerLevel level, Vec3 center, BlockPos pos) {
        Vec3 top = new Vec3(pos.getX() + 0.5, pos.getY() + 1.06, pos.getZ() + 0.5);
        return clear(level, center.add(0.0, 1.0, 0.0), top) || clear(level, center, top);
    }

    private static boolean clear(ServerLevel level, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }
}
