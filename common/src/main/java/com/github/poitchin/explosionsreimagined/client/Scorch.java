package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.ExplosionsReimagined;
import com.github.poitchin.explosionsreimagined.blast.Heat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * Charred soot and cooling embers left on solid surfaces around a fresh explosion, wearing off over time (and faster in
 * rain). Only this client sees them: they leave the world's blocks alone. They are drawn on the pixels of the blocks'
 * own textures, in a few flat shades: each face gets a {@value #TILE} by {@value #TILE} tile that says how much soot and heat each pixel
 * holds, and {@link ScorchRenderer} turns that into colours.
 */
public final class Scorch {
    /** Marks with soot on the ground. */
    private static final int MAX_PATCHES = 32;
    /** Marks that wait for their first bake, which many blasts in mid-air turn out to leave nothing at. They cost next to nothing until then. */
    private static final int MAX_WAITING = 64;
    /** By how much bare craters go ahead of equal ones that only get more soot. */
    private static final float BARE_URGENCY = 4.0F;
    /** Past these, the faintest go. */
    private static final int MAX_FACES = 8000;
    /** Pixels along the side of a block. */
    static final int TILE = 16;
    /** Soot is worked out at this many places each way on a face, plus one, and in between for its pixels; wide marks fewer. */
    private static final int DETAIL = 4;
    private static final int WIDE_DETAIL = 2;
    private static final float WIDE_REACH = 14.0F;
    /** How many ticks to wait for the server's crater to arrive after the explosion packet, if nothing is seen to change sooner. */
    private static final int BAKE_DELAY = 3;
    /** The longest a mark puts off baking while more blasts keep coming, so what they dug isn't bare for long. */
    private static final int REBAKE_LIMIT = 6;
    /** Wide marks take longer to bake: they wait for a pause in the chain, and may put it off for longer. */
    private static final int WIDE_REBAKE_DELAY = 10;
    private static final int WIDE_REBAKE_LIMIT = 20;
    /** Maximum distinct sub-blast origins kept on a merged chain mark so visibility and soot reach every sub-crater. */
    private static final int MAX_SPOTS = 8;
    private static final double MIN_SPOT_GAP = 3.5;
    private static final int MAX_CHANGED_SECTIONS = 256;
    private static final float MAX_SOOT_ALPHA = 0.94F;
    private static final float MIN_FACE_ALPHA = 0.08F;
    /** Tiny nudge off the block face on top of VIEW_OFFSET_Z_LAYERING to prevent grazing-angle z-fighting. */
    private static final float NORMAL_OFFSET = 0.002F;
    /** After a block of a patch changes, how many ticks until its faces are looked over: more tend to follow at once. */
    private static final int VALIDATE_DELAY = 2;
    /** Wide marks have thousands of faces to look over and send again. */
    private static final int WIDE_VALIDATE_DELAY = 4;
    /** How often they are anyway, for the light on them and for chunks that went. */
    private static final int VALIDATE_INTERVAL = 100;
    /** Window (in ticks) after a blast during which newly landed rubble triggers a re-bake so it gets scorched too. */
    private static final float RUBBLE_WINDOW = Heat.SETTLED;
    private static final int MAX_REBAKES = 3;
    /** A block's top smokes while as many of its pixels as this glow: the very last sparks don't. */
    private static final int SMOKING_PIXELS = 8;
    /** How much soot, of 255, each of the shades in {@code scorch.glsl} takes at least, the thinnest first. */
    private static final int[] SHADES = {57, 97, 148};
    /** Puffs of smoke off embers in a tick, over all marks, so that a field of craters doesn't fill the sky. */
    private static final int MAX_WISPS = 3;
    /** How far from a mark its embers are still seen to smoke. */
    private static final double SMOKE_RANGE = 96.0;

    /**
     * Unit-cube vertex offsets [dir][corner][xyz] in counter-clockwise winding order matching each face's outward
     * normal, as the backs of faces aren't drawn.
     */
    private static final float[][][] FACE_CORNERS = {
        // DOWN (0, -1, 0)
        {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}},
        // UP (0, +1, 0)
        {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}},
        // NORTH (0, 0, -1)
        {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}},
        // SOUTH (0, 0, +1)
        {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}},
        // WEST (-1, 0, 0)
        {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}},
        // EAST (+1, 0, 0)
        {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}
    };

    private static final Direction[] DIRECTIONS = Direction.values();
    private static final List<AABB> WHOLE_BLOCK = List.of(new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0));
    /** The longest a streak gets, as a share of the reach. */
    private static final float LONGEST_STREAK = 1.1F;

    static final class Face {
        final int x;
        final int y;
        final int z;
        final Direction dir;
        /** For blocks that aren't whole, and may change shape. */
        final @Nullable BlockState state;
        /** On the block's outer side, where a neighbour can cover it. */
        final boolean outer;
        /** Its four corners, each as x, y, z within the block and u, v on its tile. */
        final float[] corners;
        final float peak;
        /** How hot its hottest pixels are at first, 0 to 1. */
        final float heat;
        /** Its pixels, while the next bake may still add to them. They aren't written to once it is made. */
        byte @Nullable [] pixels;
        /** Which tile of the patch's texture is its own. */
        int tile;
        /** How bright it is here, 0 to 15, looked up now and then so torches and nightfall shade the soot. */
        int light = 15;
        /** The same, apart: from lamps and from the sky, which shader packs light each in their own way. */
        int blockLight;
        int skyLight = 15;
        boolean removed;

        Face(int x, int y, int z, Direction dir, @Nullable BlockState state, boolean outer, float[] corners, float peak, float heat, byte[] pixels) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.dir = dir;
            this.state = state;
            this.outer = outer;
            this.corners = corners;
            this.peak = peak;
            this.heat = heat;
            this.pixels = pixels;
        }
    }

    /** Faces and the texture with their tiles. */
    record Baked(List<Face> faces, ScorchRenderer.@Nullable Tiles tiles) {
        static final Baked NOTHING = new Baked(new ArrayList<>(), null);
    }

    private record Side(int x, int y, int z, Direction dir) {
    }

    /** One face of the next bake: what the blasts leave on it now, if anything, and what was there. */
    private record Piece(@Nullable Candidate fresh, List<Face> old, float peak) {
    }

    /**
     * A spot where the embers smoke for a while, before another one does.
     *
     * @param until  the mark's age when it stops
     * @param period how many ticks lie between its bursts
     */
    private record Wisp(Face face, float until, float period, float phase, float vigor, double leanX, double leanZ) {
    }

    /** One blast site recorded on a mark: single blasts have one, merged chains keep spaced sub-craters. */
    record Spot(Vec3 pos, float reach) {
    }

    private static final class Patch {
        Vec3 center;
        float radius;
        final int seed;
        int sootColor;
        int emberColor;
        Heat heat;
        int emberTicks;
        int smokeColor;
        float smokeLinger;
        int holdTicks;
        int fadeTicks;
        /** Ticks until (re-)baking geometry from the world; 0 when baked and current. */
        int bakeWait;
        /** For how many ticks a bake has been due. */
        int waited;
        /** Whether to bake once more after the next one, which may come too soon for the latest blast's crater. */
        boolean again;
        boolean baked;
        /** Ticks until its faces are looked over, after a block changed; 0 when there is no need. */
        int lookWait;
        final ScorchRenderer.Mesh mesh = new ScorchRenderer.Mesh();
        /** Whether the mesh is made for a shader pack. */
        boolean forPack;
        /** The next faces, being worked out in the background. */
        @Nullable CompletableFuture<Baked> baking;
        /** Marks that became part of this one, still drawn as they were until a bake has taken over their soot. */
        final List<Patch> swallowed = new ArrayList<>();
        /** Whether anything but air was seen in its reach, so that it needn't be looked for again while it waits. */
        boolean nearGround;
        /** Those of them that the bake under way takes over. */
        final List<Patch> taken = new ArrayList<>();
        int rebakes;
        float age;
        List<Face> faces = List.of();
        /** Those of them that embers can smoke from, the hottest first. */
        List<Face> smoking = List.of();
        final List<Wisp> wisps = new ArrayList<>();
        /** Distinct sub-blast origins merged into this mark. */
        final List<Spot> spots = new ArrayList<>();
        /** What the mesh's places are measured from: the centre may move on before the next bake. */
        Vec3 origin;
        AABB bounds;

        Patch(Vec3 center, float radius, int seed, BlastProfile profile, int smokeColor) {
            this.center = center;
            this.origin = center;
            this.radius = radius;
            this.seed = seed;
            this.forPack = IrisCompat.drawsScorch();
            this.spots.add(new Spot(center, reach(Math.min(radius, 12.0F))));
            this.applyProfile(profile, smokeColor);
            this.bakeWait = BAKE_DELAY;
            this.bounds = boundsFor(center, reach(radius), this.spots);
        }

        void applyProfile(BlastProfile profile, int smokeColor) {
            this.sootColor = sootColor(profile);
            this.emberColor = emberColor(profile);
            this.heat = heat(profile);
            this.smokeColor = smokeColor;
            this.smokeLinger = profile.smoke().linger();
            this.updateDurations();
        }

        void mergeProfile(BlastProfile profile, int smokeColor, float incomingRadius) {
            Heat incoming = heat(profile);
            this.heat = Heat.hotter(this.heat, incoming);
            if (incomingRadius >= this.radius * 0.5F || incoming.strength() >= this.heat.strength()) {
                this.sootColor = sootColor(profile);
                this.emberColor = emberColor(profile);
                this.smokeColor = smokeColor;
                this.smokeLinger = Math.max(this.smokeLinger, profile.smoke().linger());
            }
            this.updateDurations();
        }

        void updateDurations() {
            this.emberTicks = this.heat.ticks(this.radius);
            this.holdTicks = holdDuration(this.radius);
            this.fadeTicks = fadeDuration(this.radius);
        }

        void recordSpot(Vec3 pos, float spotReach) {
            if (this.spots.size() >= MAX_SPOTS) {
                return;
            }
            double gap = Math.clamp(this.radius * 0.25, MIN_SPOT_GAP, 8.0);
            double gapSqr = gap * gap;
            for (Spot existing : this.spots) {
                if (existing.pos.distanceToSqr(pos) < gapSqr) {
                    return;
                }
            }
            this.spots.add(new Spot(pos, spotReach));
        }

        /** Whether any of it is on the ground, its own or that of a mark it is taking over. */
        boolean hasSoot() {
            return !this.faces.isEmpty() || !this.swallowed.isEmpty();
        }

        boolean wide() {
            return reach(this.radius) > WIDE_REACH;
        }

        int rebakeDelay() {
            return this.wide() ? WIDE_REBAKE_DELAY : BAKE_DELAY;
        }

        /** Bakes once the chain pauses, or at the latest when its soot would fall behind. The first soot doesn't wait longer for being wide. */
        void bakeSoon() {
            int wait = this.baked ? Math.min(this.rebakeDelay(), (this.wide() ? WIDE_REBAKE_LIMIT : REBAKE_LIMIT) - this.waited)
                : Math.min(BAKE_DELAY, REBAKE_LIMIT - this.waited);
            this.again |= wait < BAKE_DELAY;
            this.bakeWait = Math.max(wait, 1);
        }

        /** Who bakes next: who waited longest, big craters and bare ones counting for more. */
        float urgency() {
            return this.waited * this.radius * (this.hasSoot() ? 1.0F : BARE_URGENCY);
        }

        void swallow(Patch other) {
            // The bake under way for it, if any, is for a mark that is no more.
            other.baking = null;
            other.taken.clear();
            this.swallowed.addAll(other.swallowed);
            other.swallowed.clear();
            if (other.baked) {
                this.swallowed.add(other);
            } else {
                other.close();
            }
        }

        void close() {
            this.mesh.close();
            this.swallowed.forEach(Patch::close);
            this.swallowed.clear();
        }

        /** Has the quads sent to the graphics card again. */
        void send() {
            this.mesh.replace(this.forPack ? packVertices(this.faces, this.origin, this.mesh.rows()) : vertices(this.faces, this.origin), this.forPack);
        }

        /** Once no more blasts can join it, nothing adds to them. */
        void forgetPixels() {
            if (!this.faces.isEmpty() && this.faces.getFirst().pixels != null) {
                this.faces.forEach(face -> face.pixels = null);
            }
        }

        float totalTicks() {
            return this.holdTicks + this.fadeTicks;
        }

        /** How much of the soot is left, 1 to 0: it wears off pixel by pixel, the thinnest first, each fading out. */
        float sootLeft(float time) {
            return Math.clamp(1.0F - (time - this.holdTicks) / Math.max(this.fadeTicks, 1), 0.0F, 1.0F);
        }

        boolean hasActiveEmbers(float time) {
            return this.heat.strength() > 0.01F && time < this.emberTicks;
        }
    }

    private static final List<Patch> PATCHES = new ArrayList<>();
    /** Chunk sections where blocks changed since the last tick, so same-tick crater arrivals bake without delay. */
    private static final LongOpenHashSet CHANGED_SECTIONS = new LongOpenHashSet();
    private static int clock;

    private Scorch() {
    }

    static void clear() {
        PATCHES.forEach(Patch::close);
        PATCHES.clear();
        CHANGED_SECTIONS.clear();
    }

    /** Called for every block that changes in the client's world ({@code ClientLevelMixin}). */
    public static void blockChanged(BlockPos pos) {
        if (CHANGED_SECTIONS.size() < MAX_CHANGED_SECTIONS) {
            CHANGED_SECTIONS.add(SectionPos.asLong(pos));
        }
        for (Patch patch : PATCHES) {
            blockChanged(patch, pos);
            for (Patch other : patch.swallowed) {
                blockChanged(other, pos);
            }
        }
    }

    private static void blockChanged(Patch patch, BlockPos pos) {
        boolean opening = !patch.baked && patch.bakeWait > 1;
        if ((patch.lookWait == 0 || opening) && patch.bounds.contains(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)) {
            patch.lookWait = patch.wide() ? WIDE_VALIDATE_DELAY : VALIDATE_DELAY;
            if (opening) {
                // The crater is here: its soot belongs to the blast, and mustn't come after it.
                patch.bakeWait = 1;
            }
        }
    }

    /**
     * Schedules scorched ground for a blast if enabled and not submerged underwater.
     *
     * @param smokeColor of what rises from its embers, see {@link BlastEffects#smoulderColor}
     * @param chain      whether this blast's volume is already accounted for by a chain surge
     */
    static void add(Minecraft minecraft, Vec3 center, float radius, BlastProfile profile, @Nullable Water water, int smokeColor, boolean chain) {
        if (!BoomConfig.get().scorchedGround || radius <= 0.25F) {
            return;
        }
        // Submerged blasts are quenched by water.
        if (water != null && water.under() > 0.45F) {
            return;
        }
        double viewRange = Math.max(96.0, radius * 10.0);
        if (minecraft.gameRenderer.mainCamera().position().distanceToSqr(center) > viewRange * viewRange) {
            return;
        }
        addMark(center, radius, profile, smokeColor, chain);
    }

    static void addMark(Vec3 center, float radius, BlastProfile profile, int smokeColor, boolean alreadyCounted) {
        float clampedRadius = Math.min(radius, Heat.MAX_RADIUS);
        // Merge rapid nearby blasts (e.g. TNT chains) into one growing scorch zone rather than stacking duplicates.
        Patch target = null;
        for (Patch patch : PATCHES) {
            if (patch.age < Heat.MERGE_WINDOW) {
                double mergeReach = Heat.mergeReach(patch.radius, clampedRadius);
                if (patch.center.distanceToSqr(center) < mergeReach * mergeReach) {
                    target = patch;
                    break;
                }
            }
        }
        if (target != null) {
            mergeInto(target, center, clampedRadius, profile, smokeColor, alreadyCounted);
            absorbOverlapping(target, alreadyCounted);
            return;
        }
        evictDownTo(MAX_WAITING - 1, false);
        int seed = mixHash(Mth.floor(center.x * 16.0), Mth.floor(center.y * 16.0), Mth.floor(center.z * 16.0) ^ clock);
        Patch created = new Patch(center, clampedRadius, seed, profile, smokeColor);
        if (craterArrivedNear(center, reach(clampedRadius))) {
            created.bakeWait = 1;
        }
        PATCHES.add(created);
    }

    private static void mergeInto(Patch patch, Vec3 center, float clampedRadius, BlastProfile profile, int smokeColor, boolean alreadyCounted) {
        patch.recordSpot(center, reach(Math.min(clampedRadius, 12.0F)));
        double v0 = cube(patch.radius);
        double v1 = cube(clampedRadius);
        if (alreadyCounted) {
            if (clampedRadius > patch.radius) {
                patch.center = patch.center.lerp(center, (v1 - v0) / v1);
                patch.radius = clampedRadius;
            }
        } else {
            double total = v0 + v1;
            patch.center = patch.center.lerp(center, v1 / total);
            patch.radius = Math.min((float) Math.cbrt(total), Heat.MAX_RADIUS);
        }
        patch.age = 0.0F;
        patch.rebakes = 0;
        patch.mergeProfile(profile, smokeColor, clampedRadius);
        if (!patch.baked && craterArrivedNear(center, reach(patch.radius))) {
            patch.bakeWait = 1;
        } else {
            patch.bakeSoon();
        }
        // Never smaller: soot stays where the mark reached before, even when its middle moves on.
        patch.bounds = patch.bounds.minmax(boundsFor(patch.center, reach(patch.radius), patch.spots));
    }

    /** Folds in any other young marks that the growing patch now overlaps, preventing stacked duplicate quads. */
    private static void absorbOverlapping(Patch target, boolean alreadyCounted) {
        boolean absorbed;
        do {
            absorbed = false;
            for (Iterator<Patch> it = PATCHES.iterator(); it.hasNext(); ) {
                Patch other = it.next();
                if (other == target || other.age >= Heat.MERGE_WINDOW) {
                    continue;
                }
                double mergeReach = Heat.mergeReach(target.radius, other.radius);
                if (target.center.distanceToSqr(other.center) < mergeReach * mergeReach) {
                    for (Spot spot : other.spots) {
                        target.recordSpot(spot.pos, spot.reach);
                    }
                    if (alreadyCounted) {
                        target.radius = Math.max(target.radius, other.radius);
                    } else {
                        double v0 = cube(target.radius);
                        double v1 = cube(other.radius);
                        double total = v0 + v1;
                        target.center = target.center.lerp(other.center, v1 / total);
                        target.radius = Math.min((float) Math.cbrt(total), Heat.MAX_RADIUS);
                    }
                    target.heat = Heat.hotter(target.heat, other.heat);
                    target.smokeLinger = Math.max(target.smokeLinger, other.smokeLinger);
                    target.updateDurations();
                    target.bounds = target.bounds.minmax(other.bounds).minmax(boundsFor(target.center, reach(target.radius), target.spots));
                    target.swallow(other);
                    it.remove();
                    absorbed = true;
                }
            }
        } while (absorbed);
    }

    private static boolean craterArrivedNear(Vec3 center, float reach) {
        if (CHANGED_SECTIONS.isEmpty()) {
            return false;
        }
        double r = Math.min(reach, 8.0);
        int minSX = SectionPos.blockToSectionCoord(Mth.floor(center.x - r));
        int maxSX = SectionPos.blockToSectionCoord(Mth.floor(center.x + r));
        int minSY = SectionPos.blockToSectionCoord(Mth.floor(center.y - r));
        int maxSY = SectionPos.blockToSectionCoord(Mth.floor(center.y + r));
        int minSZ = SectionPos.blockToSectionCoord(Mth.floor(center.z - r));
        int maxSZ = SectionPos.blockToSectionCoord(Mth.floor(center.z + r));
        for (int sx = minSX; sx <= maxSX; sx++) {
            for (int sy = minSY; sy <= maxSY; sy++) {
                for (int sz = minSZ; sz <= maxSZ; sz++) {
                    if (CHANGED_SECTIONS.contains(SectionPos.asLong(sx, sy, sz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Higher score is evicted first: oldest among equals, and small stray marks before a fresh major crater. */
    static float evictionScore(float age, float totalTicks, float radius) {
        float progress = age / Math.max(totalTicks, 1.0F);
        return (progress + 0.05F) / Math.max(radius, 1.0F);
    }

    /** Those that only wait for soot are counted apart, so that blasts in mid-air never take the soot off the ground. */
    private static void evictDownTo(int most, boolean sooty) {
        long over = PATCHES.stream().filter(patch -> patch.hasSoot() == sooty).count() - most;
        while (over > 0 && evictOldest(sooty)) {
            over--;
        }
    }

    private static boolean evictOldest(boolean sooty) {
        int worst = -1;
        boolean worstAtGround = true;
        float highestScore = -1.0F;
        for (int i = 0; i < PATCHES.size(); i++) {
            Patch p = PATCHES.get(i);
            // The one being baked is about to get its soot.
            if (p.hasSoot() != sooty || p.baking != null) {
                continue;
            }
            // Those that may turn out to be in mid-air go before any that are known to have ground in reach.
            boolean atGround = p.baked || p.nearGround;
            float score = evictionScore(p.age, p.totalTicks(), p.radius);
            if (worst < 0 || (atGround == worstAtGround ? score > highestScore : !atGround)) {
                highestScore = score;
                worstAtGround = atGround;
                worst = i;
            }
        }
        if (worst < 0) {
            return false;
        }
        PATCHES.remove(worst).close();
        return true;
    }

    /** Lets the oldest go once more marks than that have soot. */
    static void makeRoom() {
        evictDownTo(MAX_PATCHES, true);
    }

    static void tick(Minecraft minecraft, ClientLevel level) {
        if (!BoomConfig.get().scorchedGround) {
            clear();
            return;
        }
        clock++;
        CHANGED_SECTIONS.clear();
        boolean raining = level.isRaining();
        BlockPos.MutableBlockPos checkPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
        boolean busy = false;
        Patch nextBake = null;
        float smoke = BoomConfig.get().smoke * BoomConfig.particleShare(minecraft);
        Vec3 eye = minecraft.gameRenderer.mainCamera().position();
        int wisps = 0;
        for (int idx = PATCHES.size() - 1; idx >= 0; idx--) {
            Patch patch = PATCHES.get(idx);
            if (patch.baking != null) {
                if (patch.baking.isDone()) {
                    adopt(level, patch);
                } else {
                    busy = true;
                }
            }
            if (patch.bakeWait > 0) {
                patch.waited++;
            }
            if (patch.bakeWait > 1) {
                patch.bakeWait--;
            } else if (patch.bakeWait == 1 && patch.baking == null) {
                if (!patch.baked && !patch.nearGround && patch.swallowed.isEmpty()) {
                    if (inMidAir(level, patch.bounds)) {
                        // Not even a turn: a big chain throws up so many that the craters' soot would come late.
                        PATCHES.remove(idx).close();
                        continue;
                    }
                    patch.nearGround = true;
                }
                if (nextBake == null || patch.urgency() > nextBake.urgency()) {
                    nextBake = patch;
                }
            }
            for (Patch other : patch.swallowed) {
                other.age += wear(level, other, raining, checkPos);
                lookOver(level, other, checkPos, neighborPos);
            }
            if (!patch.baked) {
                continue;
            }
            patch.age += wear(level, patch, raining, checkPos);
            if (patch.age >= patch.totalTicks() || (patch.faces.isEmpty() && patch.bakeWait == 0 && patch.baking == null)) {
                if (nextBake == patch) {
                    nextBake = null;
                }
                PATCHES.remove(idx).close();
                continue;
            }
            lookOver(level, patch, checkPos, neighborPos);
            if (patch.age >= Heat.MERGE_WINDOW && patch.bakeWait == 0 && patch.baking == null) {
                patch.forgetPixels();
            }
            if (smoke > 0.0F && patch.hasActiveEmbers(patch.age) && eye.distanceToSqr(patch.center) < SMOKE_RANGE * SMOKE_RANGE) {
                wisps += smoke(minecraft, level, patch, smoke, MAX_WISPS - wisps);
            }
        }
        // At most one parallel bake in flight so concurrent chain bakes don't starve chunk re-meshing.
        if (!busy && nextBake != null) {
            // What is gone by now mustn't be taken along.
            dropGone(level, nextBake, checkPos, neighborPos);
            for (Patch other : nextBake.swallowed) {
                dropGone(level, other, checkPos, neighborPos);
            }
            nextBake.bakeWait = nextBake.again ? nextBake.rebakeDelay() : 0;
            nextBake.again = false;
            nextBake.waited = 0;
            nextBake.baking = bake(level, nextBake);
        }
        // Only now that those which wore off are gone.
        makeRoom();
    }

    /** Whether there is nothing but air where a mark's soot could go. */
    private static boolean inMidAir(ClientLevel level, AABB reach) {
        int minY = Math.max(level.getMinY(), Mth.floor(reach.minY));
        int maxY = Math.min(level.getMaxY(), Mth.floor(reach.maxY));
        return onlyAir(Mth.floor(reach.minX), minY, Mth.floor(reach.minZ), Mth.floor(reach.maxX), maxY, Mth.floor(reach.maxZ), (x, y, z) -> {
            LevelChunk chunk = level.getChunk(x, z);
            return chunk.getSection(chunk.getSectionIndexFromSectionY(y));
        });
    }

    /** The 16 blocks cubed at these section coordinates. */
    interface Sections {
        LevelChunkSection at(int x, int y, int z);
    }

    /** From below, where the ground tends to be. Up in the sky whole sections are air, and there are few to ask. */
    static boolean onlyAir(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, Sections sections) {
        for (int sy = minY >> 4; sy <= maxY >> 4; sy++) {
            for (int sx = minX >> 4; sx <= maxX >> 4; sx++) {
                for (int sz = minZ >> 4; sz <= maxZ >> 4; sz++) {
                    LevelChunkSection section = sections.at(sx, sy, sz);
                    if (section.hasOnlyAir()) {
                        continue;
                    }
                    for (int y = Math.max(minY, sy << 4); y <= Math.min(maxY, (sy << 4) + 15); y++) {
                        for (int x = Math.max(minX, sx << 4); x <= Math.min(maxX, (sx << 4) + 15); x++) {
                            for (int z = Math.max(minZ, sz << 4); z <= Math.min(maxZ, (sz << 4) + 15); z++) {
                                if (!section.getBlockState(x & 15, y & 15, z & 15).isAir()) {
                                    return false;
                                }
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    /** By how much a mark ages in a tick: rain washes soot away and cools embers faster under open sky. */
    private static float wear(ClientLevel level, Patch patch, boolean raining, BlockPos.MutableBlockPos pos) {
        return raining && level.isRainingAt(pos.set(Mth.floor(patch.center.x), Mth.floor(patch.center.y) + 1, Mth.floor(patch.center.z))) ? 3.0F : 1.0F;
    }

    /** Looks its faces over if it is time to, also while a bake is due: soot mustn't hang in the air where a blast dug on. */
    private static void lookOver(ClientLevel level, Patch patch, BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos neighbor) {
        if (patch.lookWait > 1) {
            patch.lookWait--;
        } else if (patch.lookWait == 1 || (clock + patch.seed) % VALIDATE_INTERVAL == 0) {
            validate(level, patch, pos, neighbor);
        }
    }

    private static void validate(ClientLevel level, Patch patch, BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos neighbor) {
        patch.lookWait = 0;
        if (validateFaces(level, patch, pos, neighbor)) {
            patch.smoking = smoking(patch.faces);
            patch.send();
        }
    }

    /** Looks its faces over early, just before a bake. What only changed in brightness can wait: the bake sends it all again. */
    private static void dropGone(ClientLevel level, Patch patch, BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos neighbor) {
        if (patch.lookWait == 0) {
            return;
        }
        patch.lookWait = 0;
        int before = patch.faces.size();
        validateFaces(level, patch, pos, neighbor);
        if (patch.faces.size() != before) {
            patch.smoking = smoking(patch.faces);
            patch.send();
        }
    }

    /** Puts the faces that were worked out in the background in place. */
    private static void adopt(ClientLevel level, Patch patch) {
        Baked baked = patch.baking.exceptionally(problem -> {
            ExplosionsReimagined.LOG.error("Couldn't work out where a blast's soot goes", problem);
            return Baked.NOTHING;
        }).join();
        patch.faces = baked.faces;
        patch.baking = null;
        patch.baked = true;
        patch.forPack = IrisCompat.drawsScorch();
        // The world may have moved on meanwhile; this also lights them.
        validateFaces(level, patch, new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos());
        patch.wisps.clear();
        patch.smoking = smoking(patch.faces);
        patch.origin = patch.center;
        patch.mesh.replace(baked.tiles);
        patch.send();
        // Their soot is part of this one's now.
        patch.swallowed.removeAll(patch.taken);
        patch.taken.forEach(Patch::close);
        patch.taken.clear();
    }

    private static List<Face> smoking(List<Face> faces) {
        return faces.stream().filter(face -> face.dir == Direction.UP && face.heat > 0.1F)
            .sorted(Comparator.comparingDouble((Face face) -> face.heat).reversed()).toList();
    }

    /**
     * Lets thin smoke up from embers that still glow, a few spots at a time and ever fewer as they go out.
     *
     * @return how many puffs that took
     */
    private static int smoke(Minecraft minecraft, ClientLevel level, Patch patch, float amount, int most) {
        float coldest = patch.heat.coldest(patch.age, patch.radius);
        int glowing = 0;
        while (glowing < patch.smoking.size() && patch.smoking.get(glowing).heat > coldest) {
            glowing++;
        }
        patch.wisps.removeIf(wisp -> patch.age >= wisp.until || wisp.face.heat <= coldest || wisp.face.removed);
        RandomSource random = level.getRandom();
        if (patch.wisps.size() < smokingSpots(patch.radius, glowing)) {
            float strength = 0.7F + random.nextFloat() * 0.5F;
            double lean = random.nextDouble() * Math.TAU;
            double leaning = 0.006 + random.nextDouble() * 0.014;
            patch.wisps.add(new Wisp(patch.smoking.get(random.nextInt(glowing)), patch.age + 40.0F + random.nextInt(60), 14.0F + random.nextFloat() * 12.0F,
                random.nextFloat(), strength, Math.cos(lean) * leaning, Math.sin(lean) * leaning));
        }
        int made = 0;
        float scale = BlastEffects.puffScale(patch.radius / 4.0F);
        for (Wisp wisp : patch.wisps) {
            double burst = Math.sin(Math.PI * (patch.age / wisp.period + wisp.phase));
            // It takes over from the crater's first smoke as that thins out.
            float wanted = 0.32F * amount * wisp.vigor * smokeRamp(patch.age) * (float) (burst * burst);
            for (int i = BlastEffects.count(random, wanted); i > 0 && made < most; i--) {
                Face face = wisp.face;
                float size = Mth.sqrt(scale) * (0.30F + random.nextFloat() * 0.16F) * wisp.vigor;
                double rise = Math.sqrt(scale) * wisp.vigor;
                minecraft.particleEngine.add(new PuffParticle(level, face.x + 0.2 + random.nextDouble() * 0.6, face.y + face.corners[1] + 0.05,
                    face.z + 0.2 + random.nextDouble() * 0.6, (random.nextDouble() - 0.5) * 0.015 + wisp.leanX, (0.05 + random.nextDouble() * 0.03) * rise,
                    (random.nextDouble() - 0.5) * 0.015 + wisp.leanZ, (int) ((40 + random.nextInt(35)) * patch.smokeLinger), size * 0.5F, size * 1.5F, 0.035F,
                    0.965, 0.003 * rise, patch.smokeColor));
                made++;
            }
        }
        return made;
    }

    /** From how many spots embers smoke at once, by how many blocks still glow. */
    static int smokingSpots(float radius, int glowing) {
        return Math.min(3 + (int) (radius / 4.0F), (glowing + 5) / 6);
    }

    static float smokeRamp(float age) {
        return Math.clamp((age - 15.0F) / 40.0F, 0.0F, 1.0F);
    }

    /** @return whether it looks different now */
    private static boolean validateFaces(ClientLevel level, Patch patch, BlockPos.MutableBlockPos pos, BlockPos.MutableBlockPos neighbor) {
        if (patch.faces.isEmpty()) {
            return false;
        }
        boolean relit = false;
        boolean coveredByNewBlock = false;
        int before = patch.faces.size();
        int broken = 0;
        for (Iterator<Face> it = patch.faces.iterator(); it.hasNext(); ) {
            Face face = it.next();
            pos.set(face.x, face.y, face.z);
            if (!level.hasChunkAt(pos)) {
                face.removed = true;
                it.remove();
                continue;
            }
            neighbor.set(face.x + face.dir.getStepX(), face.y + face.dir.getStepY(), face.z + face.dir.getStepZ());
            BlockState state = level.getBlockState(pos);
            BlockState adj = level.getBlockState(neighbor);
            boolean there = face.state == null ? state.isSolidRender() : state == face.state;
            boolean covered = face.outer && adj.isSolidRender();
            if (!there || covered || !adj.getFluidState().isEmpty()) {
                if (there && covered) {
                    coveredByNewBlock = true;
                } else if (!there) {
                    broken++;
                }
                face.removed = true;
                it.remove();
                continue;
            }
            int light = level.getMaxLocalRawBrightness(neighbor);
            int blockLight = level.getBrightness(LightLayer.BLOCK, neighbor);
            int skyLight = level.getBrightness(LightLayer.SKY, neighbor);
            relit |= patch.forPack ? blockLight != face.blockLight || skyLight != face.skyLight : light != face.light;
            face.light = light;
            face.blockLight = blockLight;
            face.skyLight = skyLight;
        }
        // When thrown rubble lands back onto the crater/rim shortly after the blast, re-bake once it settles so the
        // landed blocks pick up the soot smoothly instead of leaving clean green squares.
        // The same when later blasts of a chain dig on, and lay bare blocks that weren't there to be scorched.
        boolean dugUp = broken > 8 && (broken * 12 > before || broken >= 32);
        if ((coveredByNewBlock || dugUp) && patch.bakeWait == 0 && patch.baking == null && patch.age < RUBBLE_WINDOW && patch.rebakes < MAX_REBAKES) {
            patch.rebakes++;
            patch.bakeWait = dugUp ? 12 : 4;
        }
        return relit || patch.faces.size() != before;
    }

    /** The faces' corners, as {@link ScorchRenderer}'s shader takes them. */
    private static ByteBuffer vertices(List<Face> faces, Vec3 origin) {
        ByteBuffer out = ByteBuffer.allocateDirect(faces.size() * 4 * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize()).order(ByteOrder.nativeOrder());
        for (Face face : faces) {
            float ox = (float) (face.x - origin.x) + face.dir.getStepX() * NORMAL_OFFSET;
            float oy = (float) (face.y - origin.y) + face.dir.getStepY() * NORMAL_OFFSET;
            float oz = (float) (face.z - origin.z) + face.dir.getStepZ() * NORMAL_OFFSET;
            // Shaded by the way they face, as the blocks under them are.
            float side = switch (face.dir) {
                case UP -> 1.0F;
                case DOWN -> 0.5F;
                case NORTH, SOUTH -> 0.8F;
                case WEST, EAST -> 0.6F;
            };
            byte light = unorm((0.28F + 0.72F * (face.light / 15.0F)) * side);
            int across = face.tile % ScorchRenderer.Tiles.ACROSS;
            int down = face.tile / ScorchRenderer.Tiles.ACROSS;
            float[] all = face.corners;
            for (int v = 0; v < all.length; v += 5) {
                out.putFloat(ox + all[v]).putFloat(oy + all[v + 1]).putFloat(oz + all[v + 2]);
                // In tiles: the shader knows how many there are. A hair inside its own, so the next one never shows.
                out.putFloat(across + Math.clamp(all[v + 3], 0.002F, 0.998F)).putFloat(down + Math.clamp(all[v + 4], 0.002F, 0.998F));
                out.put(light).put(light).put(light).put((byte) -1);
            }
        }
        return out.flip();
    }

    /** The same for {@link ScorchRenderer#PACK_FORMAT}, whose shades are up to the pack. */
    private static ByteBuffer packVertices(List<Face> faces, Vec3 origin, int rows) {
        ByteBuffer out = ByteBuffer.allocateDirect(faces.size() * 4 * ScorchRenderer.PACK_FORMAT.getVertexSize()).order(ByteOrder.nativeOrder());
        for (Face face : faces) {
            Direction dir = face.dir;
            float ox = (float) (face.x - origin.x) + dir.getStepX() * NORMAL_OFFSET;
            float oy = (float) (face.y - origin.y) + dir.getStepY() * NORMAL_OFFSET;
            float oz = (float) (face.z - origin.z) + dir.getStepZ() * NORMAL_OFFSET;
            int across = face.tile % ScorchRenderer.Tiles.ACROSS;
            int down = face.tile / ScorchRenderer.Tiles.ACROSS;
            float[] all = face.corners;
            // Which way the tile's pixels run across the face.
            float[][] cube = FACE_CORNERS[dir.ordinal()];
            for (int v = 0; v < all.length; v += 5) {
                out.putFloat(ox + all[v]).putFloat(oy + all[v + 1]).putFloat(oz + all[v + 2]);
                out.putFloat((across + Math.clamp(all[v + 3], 0.002F, 0.998F)) / ScorchRenderer.Tiles.ACROSS).putFloat((down + Math.clamp(all[v + 4], 0.002F, 0.998F)) / rows);
                out.putInt(-1);
                out.putInt(OverlayTexture.NO_OVERLAY);
                out.putShort((short) (face.blockLight << 4)).putShort((short) (face.skyLight << 4));
                out.put((byte) (dir.getStepX() * 127)).put((byte) (dir.getStepY() * 127)).put((byte) (dir.getStepZ() * 127)).put((byte) 0);
                out.putFloat((across + (all[3] + all[13]) / 2.0F) / ScorchRenderer.Tiles.ACROSS).putFloat((down + (all[4] + all[14]) / 2.0F) / rows);
                for (int axis = 0; axis < 3; axis++) {
                    out.put((byte) ((cube[3][axis] - cube[0][axis]) * 127.0F));
                }
                out.put((byte) 127);
            }
        }
        return out.flip();
    }

    private static byte unorm(float value) {
        return (byte) Math.round(Math.clamp(value, 0.0F, 1.0F) * 255.0F);
    }

    private record Partial(BlockPos pos, BlockState state, List<AABB> boxes) {
    }

    /**
     * Copies the blocks around the crater, then works out in the background how much soot and how many embers each part of
     * their exposed surfaces holds: too much for one frame.
     */
    private static CompletableFuture<Baked> bake(ClientLevel level, Patch patch) {
        Vec3 center = patch.center;
        if (!level.hasChunkAt(BlockPos.containing(center))) {
            return CompletableFuture.completedFuture(Baked.NOTHING);
        }
        float reach = reach(patch.radius);
        double outer = reach * LONGEST_STREAK + 0.9;
        double vertical = reach * (LONGEST_STREAK / 1.05) + 0.9;
        List<Spot> spots = List.copyOf(patch.spots);
        double lowX = center.x - outer;
        double highX = center.x + outer;
        double lowY = center.y - vertical;
        double highY = center.y + vertical;
        double lowZ = center.z - outer;
        double highZ = center.z + outer;
        double minSpotY = center.y;
        if (spots.size() > 1) {
            double hLimit = outer + 12.0;
            double vLimit = vertical + 12.0;
            for (Spot spot : spots) {
                double sOuter = spot.reach * LONGEST_STREAK + 0.9;
                double sVert = spot.reach * (LONGEST_STREAK / 1.05) + 0.9;
                lowX = Math.min(lowX, Math.max(spot.pos.x - sOuter, center.x - hLimit));
                highX = Math.max(highX, Math.min(spot.pos.x + sOuter, center.x + hLimit));
                lowY = Math.min(lowY, Math.max(spot.pos.y - sVert, center.y - vLimit));
                highY = Math.max(highY, Math.min(spot.pos.y + sVert, center.y + vLimit));
                lowZ = Math.min(lowZ, Math.max(spot.pos.z - sOuter, center.z - hLimit));
                highZ = Math.max(highZ, Math.min(spot.pos.z + sOuter, center.z + hLimit));
                minSpotY = Math.min(minSpotY, spot.pos.y);
            }
        }
        int minX = Mth.floor(lowX);
        int maxX = Mth.floor(highX);
        int minY = Math.max(level.getMinY(), Mth.floor(lowY));
        int maxY = Math.min(level.getMaxY(), Mth.floor(highY));
        int minZ = Mth.floor(lowZ);
        int maxZ = Mth.floor(highZ);
        if (maxY < minY) {
            return CompletableFuture.completedFuture(Baked.NOTHING);
        }

        // The patch can grow while this runs, so only what it is now goes along.
        Blast blast = new Blast(center, patch.radius, reach, patch.seed, spots, minSpotY);
        Land land = Land.copy(level, minX, minY, minZ, maxX, maxY, maxZ);
        // The soot on the ground already: this adds to it, so that it never moves or thins until it wears off.
        List<Face> before = new ArrayList<>(patch.faces);
        patch.taken.clear();
        patch.taken.addAll(patch.swallowed);
        patch.taken.forEach(other -> before.addAll(other.faces));
        return CompletableFuture.supplyAsync(() -> bakeFaces(land, blast, before, outer, minX, minY, minZ, maxX, maxY, maxZ), Util.backgroundExecutor());
    }

    /** A copy of the blocks around a blast, to go through in the background: around a big one there are too many for one frame. */
    private record Land(int minX, int minY, int minZ, int sizeX, int sizeY, @Nullable LevelChunkSection[] sections) {
        static Land copy(ClientLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            int fromX = SectionPos.blockToSectionCoord(minX);
            int fromY = SectionPos.blockToSectionCoord(minY);
            int fromZ = SectionPos.blockToSectionCoord(minZ);
            int sizeX = SectionPos.blockToSectionCoord(maxX) - fromX + 1;
            int sizeY = SectionPos.blockToSectionCoord(maxY) - fromY + 1;
            int sizeZ = SectionPos.blockToSectionCoord(maxZ) - fromZ + 1;
            LevelChunkSection[] sections = new LevelChunkSection[sizeX * sizeY * sizeZ];
            for (int x = 0; x < sizeX; x++) {
                for (int z = 0; z < sizeZ; z++) {
                    LevelChunk chunk = level.getChunk(fromX + x, fromZ + z);
                    for (int y = 0; y < sizeY; y++) {
                        LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(fromY + y));
                        sections[(z * sizeX + x) * sizeY + y] = section.hasOnlyAir() ? null : section.copy();
                    }
                }
            }
            return new Land(fromX, fromY, fromZ, sizeX, sizeY, sections);
        }

        /** The 16 blocks cubed that this one is in, or null if they are all air. */
        @Nullable LevelChunkSection section(int x, int y, int z) {
            return this.sections[(((z >> 4) - this.minZ) * this.sizeX + (x >> 4) - this.minX) * this.sizeY + (y >> 4) - this.minY];
        }
    }

    private static ScorchSight look(Land land, Blast blast, double outer, List<Partial> partial, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        ScorchSight sight = new ScorchSight(minX, minY, minZ, maxX, maxY, maxZ);
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                if (!blast.withinXZ(bx + 0.5, bz + 0.5, outer)) {
                    continue;
                }
                for (int by = minY; by <= maxY; by++) {
                    LevelChunkSection section = land.section(bx, by, bz);
                    if (section == null) {
                        // On to the next one up.
                        by |= 15;
                        continue;
                    }
                    if (!blast.within(bx + 0.5, by + 0.5, bz + 0.5, outer)) {
                        continue;
                    }
                    BlockState state = section.getBlockState(bx & 15, by & 15, bz & 15);
                    if (state.isAir()) {
                        continue;
                    }
                    if (!state.getFluidState().isEmpty()) {
                        sight.fluid(bx, by, bz);
                    }
                    if (state.isSolidRender()) {
                        sight.wholeBlock(bx, by, bz);
                    } else if (state.canOcclude() && state.getFluidState().isEmpty()) {
                        // Slabs, stairs, paths, fences: opaque, but not a whole block. Glass, leaves and plants stay clean.
                        VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, pos.set(bx, by, bz));
                        if (shape.isEmpty()) {
                            continue;
                        }
                        partial.add(new Partial(pos.immutable(), state, shape.toAabbs()));
                        AABB box = shape.bounds();
                        // Posts and other thin things let the blast around them.
                        if (box.minX <= 0.07 && box.maxX >= 0.93 && box.minZ <= 0.07 && box.maxZ >= 0.93) {
                            sight.block(bx, by, bz, Math.max(box.minY, 0.0), Math.min(box.maxY, 1.0));
                        }
                    }
                }
            }
        }
        return sight;
    }

    record Blast(Vec3 center, float radius, float reach, int seed, List<Spot> spots, double minSpotY) {
        boolean withinXZ(double x, double z, double outer) {
            double dx = x - this.center.x;
            double dz = z - this.center.z;
            if (dx * dx + dz * dz <= outer * outer) {
                return true;
            }
            if (this.spots.size() <= 1) {
                return false;
            }
            for (Spot spot : this.spots) {
                double sOuter = spot.reach * LONGEST_STREAK + 0.9;
                double sdx = x - spot.pos.x;
                double sdz = z - spot.pos.z;
                if (sdx * sdx + sdz * sdz <= sOuter * sOuter) {
                    return true;
                }
            }
            return false;
        }

        boolean within(double x, double y, double z, double outer) {
            double dx = x - this.center.x;
            double dy = y - this.center.y;
            double dz = z - this.center.z;
            if (dx * dx + dy * dy + dz * dz <= outer * outer) {
                return true;
            }
            if (this.spots.size() <= 1) {
                return false;
            }
            for (Spot spot : this.spots) {
                double sOuter = spot.reach * LONGEST_STREAK + 0.9;
                double sdx = x - spot.pos.x;
                double sdy = y - spot.pos.y;
                double sdz = z - spot.pos.z;
                if (sdx * sdx + sdy * sdy + sdz * sdz <= sOuter * sOuter) {
                    return true;
                }
            }
            return false;
        }
    }

    /** A face that passed orientation, visibility and alpha checks, ready to have its tile painted once trimmed to {@link #MAX_FACES}. */
    record Candidate(int x, int y, int z, Direction dir, @Nullable BlockState state, boolean outside, float[] quad,
        float[] soot, float[] heat, int cells, float peak) {
    }

    private static Baked bakeFaces(Land land, Blast blast, List<Face> before, double outer, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        List<Partial> partial = new ArrayList<>();
        ScorchSight sight = look(land, blast, outer, partial, minX, minY, minZ, maxX, maxY, maxZ);
        if (blast.spots.size() > 1) {
            sight.fireball(blast.center, blast.radius, blast.spots.stream().map(Spot::pos).toList());
        } else {
            sight.fireball(blast.center, blast.radius);
        }
        int detail = blast.reach > WIDE_REACH ? WIDE_DETAIL : DETAIL;
        Set<BlockPos> uneven = partial.stream().map(Partial::pos).collect(Collectors.toSet());
        // Side by side, so that the soot of a big blast doesn't come long after it.
        List<Candidate> candidates = IntStream.rangeClosed(minX, maxX).parallel().mapToObj(bx -> {
            List<Candidate> slice = new ArrayList<>();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            for (int bz = minZ; bz <= maxZ; bz++) {
                for (int by = minY; by <= maxY; by++) {
                    if (sight.whole(bx, by, bz)) {
                        bakeBlock(sight, blast, pos.set(bx, by, bz), null, WHOLE_BLOCK, uneven, detail, slice);
                    }
                }
            }
            return slice;
        }).flatMap(List::stream).collect(Collectors.toCollection(ArrayList::new));
        for (Partial at : partial) {
            bakeBlock(sight, blast, at.pos, at.state, at.boxes, uneven, detail, candidates);
        }
        return paintFaces(candidates, before, blast.seed);
    }

    /** Paints what the blasts leave on each face over what was there. */
    static Baked paintFaces(List<Candidate> candidates, List<Face> before, int seed) {
        List<Piece> pieces = pieces(candidates, before);
        if (pieces.isEmpty()) {
            return Baked.NOTHING;
        }
        // Trim before painting 16x16 pixel tiles so dropped outer faces don't waste noise work or memory.
        if (pieces.size() > MAX_FACES) {
            pieces.sort(Comparator.comparingDouble(Piece::peak).reversed());
            pieces = pieces.subList(0, MAX_FACES);
        }
        List<Face> built = pieces.parallelStream().map(piece -> paintFace(piece, seed)).collect(Collectors.toCollection(ArrayList::new));
        ScorchRenderer.Tiles tiles = new ScorchRenderer.Tiles(built.size());
        for (int i = 0; i < built.size(); i++) {
            Face face = built.get(i);
            face.tile = i;
            tiles.put(i, Objects.requireNonNull(face.pixels));
        }
        return new Baked(built, tiles);
    }

    private static List<Piece> pieces(List<Candidate> candidates, List<Face> before) {
        Map<Side, List<Face>> old = new HashMap<>();
        for (Face face : before) {
            if (face.pixels != null) {
                old.computeIfAbsent(new Side(face.x, face.y, face.z, face.dir), at -> new ArrayList<>(1)).add(face);
            }
        }
        List<Piece> pieces = new ArrayList<>(candidates.size());
        for (Candidate fresh : candidates) {
            List<Face> there = old.get(new Side(fresh.x, fresh.y, fresh.z, fresh.dir));
            List<Face> same = there == null ? List.of() : takeSame(there, fresh.quad);
            pieces.add(new Piece(fresh, same, Math.max(fresh.peak, peak(same))));
        }
        // Where none of it would land now, as when the middle of a chain moved on, the old soot stays.
        for (List<Face> there : old.values()) {
            while (!there.isEmpty()) {
                List<Face> same = takeSame(there, there.getFirst().corners);
                pieces.add(new Piece(null, same, peak(same)));
            }
        }
        return pieces;
    }

    private static float peak(List<Face> old) {
        float peak = 0.0F;
        for (Face one : old) {
            peak = Math.max(peak, one.peak);
        }
        return peak;
    }

    /** Takes out those that lie in the same place: stairs have several faces on one side. */
    private static List<Face> takeSame(List<Face> from, float[] corners) {
        List<Face> same = new ArrayList<>(from.size());
        for (Iterator<Face> it = from.iterator(); it.hasNext(); ) {
            Face one = it.next();
            boolean fits = true;
            for (int i = 0; i < corners.length && fits; i++) {
                // What they reach out by at their edges can differ.
                fits = Math.abs(one.corners[i] - corners[i]) < 0.01F;
            }
            if (fits) {
                same.add(one);
                it.remove();
            }
        }
        return same;
    }

    /** @param partial the block's state if it isn't a whole block */
    private static void bakeBlock(ScorchSight sight, Blast blast, BlockPos at, @Nullable BlockState partial, List<AABB> boxes, Set<BlockPos> uneven, int detail,
        List<Candidate> built) {
        for (Direction dir : DIRECTIONS) {
            if (dir == Direction.DOWN && at.getY() < blast.minSpotY - 0.5) {
                continue;
            }
            int nx = at.getX() + dir.getStepX();
            int ny = at.getY() + dir.getStepY();
            int nz = at.getZ() + dir.getStepZ();
            boolean covered = sight.whole(nx, ny, nz);
            if (covered && partial == null || !sight.dry(nx, ny, nz)) {
                continue;
            }
            for (AABB box : boxes) {
                double side = dir.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.0 - box.max(dir.getAxis()) : box.min(dir.getAxis());
                boolean outside = side < 0.001;
                if (outside && covered) {
                    continue;
                }
                Candidate candidate = evaluateFace(sight, blast, at, partial, box, boxes.size() == 1, dir, outside, uneven, detail);
                if (candidate != null) {
                    built.add(candidate);
                }
            }
        }
    }

    /** @param alone whether this box is the whole of its block */
    static @Nullable Candidate evaluateFace(ScorchSight sight, Blast blast, BlockPos at, @Nullable BlockState state, AABB box, boolean alone, Direction dir,
        boolean outside, Set<BlockPos> uneven, int cells) {
        float[][] corners = FACE_CORNERS[dir.ordinal()];
        int across = cells + 1;
        int total = across * across;
        float[] places = new float[total * 3];
        float[] orient = new float[total];
        float[] soot = new float[total];
        float[] heat = new float[total];
        for (int i = 0; i < across; i++) {
            for (int j = 0; j < across; j++) {
                int v = i * across + j;
                for (int axis = 0; axis < 3; axis++) {
                    places[v * 3 + axis] = within(box, corners, axis, (float) i / cells, (float) j / cells);
                }
            }
        }
        float peak = evaluateOrigin(sight, -1, blast.center, blast.reach, blast.seed, at, dir, across, places, orient, soot, heat);
        if (blast.spots.size() > 1) {
            double bx = at.getX() + 0.5;
            double by = at.getY() + 0.5;
            double bz = at.getZ() + 0.5;
            for (int s = 0; s < blast.spots.size(); s++) {
                Spot spot = blast.spots.get(s);
                double limit = spot.reach * LONGEST_STREAK + 1.5;
                if (spot.pos.distanceToSqr(bx, by, bz) > limit * limit) {
                    continue;
                }
                peak = Math.max(peak, evaluateOrigin(sight, s, spot.pos, spot.reach, blast.seed, at, dir, across, places, orient, soot, heat));
            }
        }
        if (peak < MIN_FACE_ALPHA) {
            return null;
        }

        // Its tile covers the block's whole side, so on slabs and posts too the soot keeps to the pixels of the block.
        int along = axis(corners[0], corners[3]);
        int down = axis(corners[0], corners[1]);
        float[] quad = new float[20];
        for (int corner = 0; corner < 4; corner++) {
            float a = corner >= 2 ? 1.0F : 0.0F;
            float b = corner == 1 || corner == 2 ? 1.0F : 0.0F;
            float[] place = {within(box, corners, 0, a, b), within(box, corners, 1, a, b), within(box, corners, 2, a, b)};
            quad[corner * 5 + 3] = Math.abs(place[along] - corners[0][along]);
            quad[corner * 5 + 4] = Math.abs(place[down] - corners[0][down]);
            // As it floats a little off the block, it would leave a gap to the next face round the edge: reach out to meet it.
            place[along] += overhang(sight, at, box, alone, uneven, along, corners[corner][along] > 0.5F);
            place[down] += overhang(sight, at, box, alone, uneven, down, corners[corner][down] > 0.5F);
            System.arraycopy(place, 0, quad, corner * 5, 3);
        }
        return new Candidate(at.getX(), at.getY(), at.getZ(), dir, state, outside, quad, soot, heat, cells, peak);
    }

    /** Evaluates one blast origin (the primary centroid when {@code spot < 0}, or a chain sub-blast) into {@code soot}/{@code heat}. */
    private static float evaluateOrigin(ScorchSight sight, int spot, Vec3 origin, float reach, int seed, BlockPos at, Direction dir, int across,
        float[] places, float[] orient, float[] soot, float[] heat) {
        int total = across * across;
        boolean any = false;
        for (int v = 0; v < total; v++) {
            orient[v] = orientationFactor(origin, at.getX() + places[v * 3], at.getY() + places[v * 3 + 1], at.getZ() + places[v * 3 + 2], dir);
            any |= orient[v] > 0.0F;
        }
        if (!any) {
            return 0.0F;
        }
        // Most faces are wholly in view or wholly hidden: only look closer at those with a shadow's edge on them.
        int last = across - 1;
        float first = seeOrigin(sight, spot, places, at, dir, 0);
        boolean even = first == seeOrigin(sight, spot, places, at, dir, last)
            && first == seeOrigin(sight, spot, places, at, dir, last * across)
            && first == seeOrigin(sight, spot, places, at, dir, total - 1)
            && first == seeOrigin(sight, spot, places, at, dir, total / 2);
        if (even && first == 0.0F) {
            return 0.0F;
        }
        float peak = 0.0F;
        for (int v = 0; v < total; v++) {
            float seen = even ? first : seeOrigin(sight, spot, places, at, dir, v);
            // Eased, so the edge of a shadow looks round rather than stepped.
            seen = seen * seen * (3.0F - 2.0F * seen) * orient[v];
            if (seen <= 0.0F) {
                continue;
            }
            double wx = at.getX() + places[v * 3];
            double wy = at.getY() + places[v * 3 + 1];
            double wz = at.getZ() + places[v * 3 + 2];
            float s = cornerSoot(origin, reach, seed, wx, wy, wz) * seen;
            float h = cornerEmber(origin, reach, seed, wx, wy, wz) * seen;
            if (s > soot[v]) {
                soot[v] = s;
            }
            if (h > heat[v]) {
                heat[v] = h;
            }
            peak = Math.max(peak, s);
        }
        return peak;
    }

    private static Face paintFace(Piece piece, int seed) {
        byte[] before = piece.old.isEmpty() ? null : piece.old.getFirst().pixels;
        if (piece.old.size() > 1) {
            before = Objects.requireNonNull(before).clone();
            for (Face over : piece.old.subList(1, piece.old.size())) {
                stack(before, Objects.requireNonNull(over.pixels));
            }
        }
        Candidate fresh = piece.fresh;
        byte[] pixels;
        if (fresh == null) {
            pixels = Objects.requireNonNull(before);
        } else {
            pixels = paintTile(fresh, seed);
            if (before != null) {
                keep(before, pixels);
            }
        }
        int[] warmth = new int[256];
        for (int at = 1; at < pixels.length; at += 4) {
            warmth[pixels[at] & 0xFF]++;
        }
        float heat = hottest(warmth);
        if (fresh == null) {
            Face old = piece.old.getFirst();
            return new Face(old.x, old.y, old.z, old.dir, old.state, old.outer, old.corners, piece.peak, heat, pixels);
        }
        return new Face(fresh.x, fresh.y, fresh.z, fresh.dir, fresh.state, fresh.outside, fresh.quad, piece.peak, heat, pixels);
    }

    /** Makes one tile of two marks that lie over each other, as dark as they look together. */
    static void stack(byte[] pixels, byte[] over) {
        for (int at = 0; at < pixels.length; at += 4) {
            int below = pixels[at] & 0xFF;
            int above = over[at] & 0xFF;
            int shades = shades(below) + shades(above);
            int soot = Math.max(below, above);
            if (shades(below) > 0 && shades(above) > 0) {
                soot = Math.max(soot, SHADES[Math.min(shades, SHADES.length) - 1]);
            }
            pixels[at] = (byte) soot;
            if (above > below) {
                pixels[at + 3] = over[at + 3];
            }
            keepHeat(over, pixels, at);
        }
    }

    /** In how many steps this much soot, of 255, comes to its shade: 0 if it can't be seen. */
    private static int shades(int soot) {
        int shades = 0;
        while (shades < SHADES.length && soot >= SHADES[shades]) {
            shades++;
        }
        return shades;
    }

    /** Puts the soot and heat that were there back wherever less would come in their place. */
    static void keep(byte[] before, byte[] pixels) {
        for (int at = 0; at < pixels.length; at += 4) {
            int was = before[at] & 0xFF;
            if (shades(was) > 0) {
                pixels[at + 3] = before[at + 3];
            }
            pixels[at] = (byte) Math.max(was, pixels[at] & 0xFF);
            keepHeat(before, pixels, at);
        }
    }

    private static void keepHeat(byte[] from, byte[] pixels, int at) {
        if ((from[at + 1] & 0xFF) > (pixels[at + 1] & 0xFF)) {
            pixels[at + 1] = from[at + 1];
            pixels[at + 2] = from[at + 2];
        }
    }

    private static byte[] paintTile(Candidate candidate, int seed) {
        float[][] corners = FACE_CORNERS[candidate.dir.ordinal()];
        float[] quad = candidate.quad;
        float a0 = quad[3];
        float b0 = quad[4];
        float aWide = Math.max(quad[13] - a0, 0.001F);
        float bWide = Math.max(quad[14] - b0, 0.001F);
        byte[] pixels = new byte[TILE * TILE * 4];
        float[] local = new float[3];
        for (int row = 0; row < TILE; row++) {
            for (int column = 0; column < TILE; column++) {
                float s = (column + 0.5F) / TILE;
                float t = (row + 0.5F) / TILE;
                float a = Math.clamp((s - a0) / aWide, 0.0F, 1.0F) * candidate.cells;
                float b = Math.clamp((t - b0) / bWide, 0.0F, 1.0F) * candidate.cells;
                for (int axis = 0; axis < 3; axis++) {
                    local[axis] = corners[0][axis] + (corners[3][axis] - corners[0][axis]) * s + (corners[1][axis] - corners[0][axis]) * t;
                }
                paint(pixels, (row * TILE + column) * 4, between(candidate.soot, candidate.cells, a, b), between(candidate.heat, candidate.cells, a, b),
                    (candidate.x + local[0]) * TILE, (candidate.y + local[1]) * TILE, (candidate.z + local[2]) * TILE, seed);
            }
        }
        return pixels;
    }

    /** How hot at least {@value #SMOKING_PIXELS} of a face's pixels are, by how many there are of each heat. */
    static float hottest(int[] warmth) {
        int found = 0;
        for (int heat = 255; heat > 0; heat--) {
            found += warmth[heat];
            if (found >= SMOKING_PIXELS) {
                return heat / 255.0F;
            }
        }
        return 0.0F;
    }

    /**
     * One pixel, as the shader takes it: how much soot, how hot, when it flickers, and which shade of soot.
     *
     * @param x its place in the world, in pixels
     */
    static void paint(byte[] pixels, int at, float soot, float heat, double x, double y, double z, int seed) {
        if (soot <= 0.0F) {
            return;
        }
        // Clumps of a few pixels, and single ones astray: the grain of the game's own dirt and stone.
        int own = mixHash(Mth.floor(x), Mth.floor(y), Mth.floor(z) ^ seed);
        float single = (own & 0xFF) / 127.5F - 1.0F;
        float clump = valueNoise(x * 0.31, y * 0.31, z * 0.31, seed ^ 0x3C6EF372);
        float grain = clump * 0.26F + single * 0.12F;
        pixels[at] = unorm(soot + grain * Math.min(soot * 3.0F, 1.0F));
        pixels[at + 3] = unorm(0.5F + clump * 0.35F + ((own >>> 8 & 0xFF) / 127.5F - 1.0F) * 0.25F);
        if (heat > 0.0F) {
            // Veins, as in magma: where the noise crosses zero, in patches.
            float vein = 1.0F - Math.abs(valueNoise(x * 0.17, y * 0.17, z * 0.17, seed ^ 0x517CC1B7)) * 3.2F;
            float patch = 0.5F + 0.5F * valueNoise(x * 0.055, y * 0.055, z * 0.055, seed ^ 0x1F83D9AB);
            pixels[at + 1] = unorm((vein + single * 0.14F) * Math.min(heat * 1.25F, 1.0F) * (0.35F + 0.75F * patch));
            pixels[at + 2] = (byte) (own >>> 16);
        }
    }

    /** A place on one side of a box: from corner 0, a runs toward corner 3 and b toward corner 1. */
    private static float within(AABB box, float[][] corners, int axis, float a, float b) {
        Direction.Axis along = axis == 0 ? Direction.Axis.X : axis == 1 ? Direction.Axis.Y : Direction.Axis.Z;
        float share = corners[0][axis] + (corners[3][axis] - corners[0][axis]) * a + (corners[1][axis] - corners[0][axis]) * b;
        return (float) Mth.lerp(share, box.min(along), box.max(along));
    }

    /** The axis two neighbouring corners differ in. */
    private static int axis(float[] from, float[] to) {
        return from[0] != to[0] ? 0 : from[1] != to[1] ? 1 : 2;
    }

    /** How far a face goes past this side of its box: as far as faces float, if there is nothing there. */
    static float overhang(ScorchSight sight, BlockPos at, AABB box, boolean alone, Set<BlockPos> uneven, int axis, boolean positive) {
        Direction.Axis along = axis == 0 ? Direction.Axis.X : axis == 1 ? Direction.Axis.Y : Direction.Axis.Z;
        boolean onBorder = positive ? box.max(along) > 0.999 : box.min(along) < 0.001;
        BlockPos next = at.relative(along, positive ? 1 : -1);
        boolean open = onBorder ? !sight.whole(next.getX(), next.getY(), next.getZ()) && !uneven.contains(next) : alone;
        return !open ? 0.0F : positive ? NORMAL_OFFSET : -NORMAL_OFFSET;
    }

    private static float between(float[] values, int cells, float a, float b) {
        int i = Math.min((int) a, cells - 1);
        int j = Math.min((int) b, cells - 1);
        int v = i * (cells + 1) + j;
        return Mth.lerp(a - i, Mth.lerp(b - j, values[v], values[v + 1]), Mth.lerp(b - j, values[v + cells + 1], values[v + cells + 2]));
    }

    private static float seeOrigin(ScorchSight sight, int spot, float[] places, BlockPos at, Direction dir, int place) {
        int v = place * 3;
        double x = at.getX() + places[v] + dir.getStepX() * 0.06;
        double y = at.getY() + places[v + 1] + dir.getStepY() * 0.06;
        double z = at.getZ() + places[v + 2] + dir.getStepZ() * 0.06;
        return spot < 0 ? sight.exposure(x, y, z) : sight.spotExposure(spot, x, y, z);
    }

    /**
     * How exposed a face's orientation is to the blast. Faces turned toward the blast get full scorch; top faces across
     * the crater rim also receive full falling soot; backs of walls stay clean.
     */
    static float orientationFactor(Vec3 center, double fx, double fy, double fz, Direction dir) {
        double dx = fx - center.x;
        double dy = fy - center.y;
        double dz = fz - center.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist < 0.25) {
            return 1.0F;
        }
        double facing = -(dx * dir.getStepX() + dy * dir.getStepY() + dz * dir.getStepZ()) / dist;
        if (dir == Direction.UP) {
            // Soot settles heavily onto flat ground around the rim even when level with or slightly above the blast centre.
            return (float) Math.clamp((facing + 0.85) / 0.75, 0.0, 1.0);
        }
        return (float) Math.clamp((facing + 0.35) / 0.5, 0.0, 1.0);
    }

    /**
     * How far the blast threw soot in the direction of a point, -1 to 1: long tongues with short gaps between. Taken from
     * the direction alone, so each streak runs straight out from the blast, across the ground and up what it meets.
     */
    static float streak(Vec3 center, float reach, int seed, double vx, double vy, double vz) {
        double dx = vx - center.x;
        // Flattened, so the ground's own height doesn't bend them near the middle.
        double dy = (vy - center.y) * 0.5;
        double dz = vz - center.z;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 0.25) {
            return 0.0F;
        }
        // More of them around a wider mark, so they stay about as wide in blocks.
        double count = Math.max(Math.clamp(reach * 0.36, 2.6, 6.5), reach * 0.295) / length;
        float broad = valueNoise(dx * count, dy * count, dz * count, seed ^ 0x2C1B3C6D);
        float fine = valueNoise(dx * count * 2.3, dy * count * 2.3, dz * count * 2.3, seed ^ 0x6A09E667);
        return Math.clamp((broad * 0.65F + fine * 0.5F) * 1.5F, -1.0F, 1.0F);
    }

    /**
     * Soot at a point (the same for every face that shares it, so there are no seams): solid in the middle, breaking up
     * into streaks toward the rim.
     */
    static float cornerSoot(Vec3 center, float reach, int seed, double vx, double vy, double vz) {
        double dx = vx - center.x;
        double dy = (vy - center.y) * 1.05;
        double dz = vz - center.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist >= reach * LONGEST_STREAK) {
            return 0.0F;
        }
        float streak = streak(center, reach, seed, vx, vy, vz);
        float terrain = valueNoise(vx * 0.40, vy * 0.40, vz * 0.40, seed);
        float warp = Math.min(0.88F + 0.14F * terrain + 0.16F * streak, LONGEST_STREAK);
        float u = (float) Math.clamp(1.0 - dist / Math.max(reach * warp, 0.5), 0.0, 1.0);
        if (u <= 0.0F) {
            return 0.0F;
        }
        float out = Math.clamp((float) (dist / reach - 0.25) / 0.45F, 0.0F, 1.0F);
        float gaps = 1.0F - out * 0.35F * (0.5F - 0.5F * streak);
        return (float) Math.pow(u, 0.72) * MAX_SOOT_ALPHA * gaps;
    }

    /** Hotter inner-core ember intensity at a point: concentrated inside the crater bowl, 0 on the outer rim. */
    static float cornerEmber(Vec3 center, float reach, int seed, double vx, double vy, double vz) {
        double dist = Heat.distance(center, vx, vy, vz);
        // Past the furthest the warp below can take them.
        if (dist >= reach * 0.8) {
            return 0.0F;
        }
        float warp = 1.0F + 0.14F * valueNoise(vx * 0.55, vy * 0.55, vz * 0.55, seed ^ 0x517CC1B7) + 0.10F * streak(center, reach, seed, vx, vy, vz);
        return Heat.at((float) (dist / Math.max(reach * warp, 0.5)));
    }

    /** Outer scorch radius in blocks: covers the crater bowl plus a clearly visible charred rim on surrounding ground. */
    static float reach(float radius) {
        return Heat.reach(radius);
    }

    static int holdDuration(float radius) {
        return Math.clamp(Math.round(240.0F + radius * 28.0F), 240, 600);
    }

    static int fadeDuration(float radius) {
        return Math.clamp(Math.round(420.0F + radius * 32.0F), 420, 900);
    }

    /** Deep charcoal tinted subtly toward the blast profile's smoke colour. */
    static int sootColor(BlastProfile profile) {
        return BlastEffects.mix(0x0E0C0B, profile.smoke().color(), 0.16F);
    }

    /** Bright, saturated glowing ember colour derived from the profile's fire glow colour. */
    static int emberColor(BlastProfile profile) {
        int glow = profile.fire().glow();
        float r = (glow >> 16 & 0xFF) / 255.0F;
        float g = (glow >> 8 & 0xFF) / 255.0F;
        float b = (glow & 0xFF) / 255.0F;
        float peak = Math.max(r, Math.max(g, b));
        if (peak < 0.01F) {
            return 0xFF6A20;
        }
        // The weakest of the three goes down most, which turns the muted glow of smoke into the clear colour of fire.
        float least = Math.min(r, Math.min(g, b));
        int cr = deepened(r, least, peak);
        int cg = deepened(g, least, peak);
        int cb = deepened(b, least, peak);
        return cr << 16 | cg << 8 | cb;
    }

    private static int deepened(float channel, float least, float peak) {
        return Math.clamp(Math.round((float) Math.pow(channel / peak, channel == least ? 2.5 : 1.25) * 255.0F), 0, 255);
    }

    static Heat heat(BlastProfile profile) {
        return Heat.of(profile.fire().burn(), profile.fire().amount(), profile.embers().amount());
    }

    /** Smooth 3D value noise in [-1, 1] for irregular scorch boundaries. */
    static float valueNoise(double x, double y, double z, int seed) {
        int ix = Mth.floor(x);
        int iy = Mth.floor(y);
        int iz = Mth.floor(z);
        float fx = (float) (x - ix);
        float fy = (float) (y - iy);
        float fz = (float) (z - iz);
        fx = fx * fx * (3.0F - 2.0F * fx);
        fy = fy * fy * (3.0F - 2.0F * fy);
        fz = fz * fz * (3.0F - 2.0F * fz);
        float c000 = lattice(ix, iy, iz, seed);
        float c100 = lattice(ix + 1, iy, iz, seed);
        float c010 = lattice(ix, iy + 1, iz, seed);
        float c110 = lattice(ix + 1, iy + 1, iz, seed);
        float c001 = lattice(ix, iy, iz + 1, seed);
        float c101 = lattice(ix + 1, iy, iz + 1, seed);
        float c011 = lattice(ix, iy + 1, iz + 1, seed);
        float c111 = lattice(ix + 1, iy + 1, iz + 1, seed);
        float x00 = Mth.lerp(fx, c000, c100);
        float x10 = Mth.lerp(fx, c010, c110);
        float x01 = Mth.lerp(fx, c001, c101);
        float x11 = Mth.lerp(fx, c011, c111);
        float y0 = Mth.lerp(fy, x00, x10);
        float y1 = Mth.lerp(fy, x01, x11);
        return Mth.lerp(fz, y0, y1);
    }

    private static float lattice(int x, int y, int z, int seed) {
        int h = mixHash(x, y, z ^ seed);
        return ((h & 0xFFFF) / 32767.5F) - 1.0F;
    }

    private static int mixHash(int x, int y, int z) {
        int h = x * 374761393 + y * 668265263 + z * 1274126177;
        h = (h ^ (h >>> 13)) * 1274126177;
        return h ^ (h >>> 16);
    }

    private static double cube(float v) {
        return (double) v * v * v;
    }

    static AABB boundsFor(Vec3 center, float reach) {
        return boundsFor(center, reach, List.of());
    }

    private static AABB boundsFor(Vec3 center, float reach, List<Spot> spots) {
        double r = reach * LONGEST_STREAK + 2.0;
        double minX = center.x - r;
        double minY = center.y - r;
        double minZ = center.z - r;
        double maxX = center.x + r;
        double maxY = center.y + r;
        double maxZ = center.z + r;
        double limit = r + 12.0;
        for (Spot spot : spots) {
            double sr = spot.reach * LONGEST_STREAK + 2.0;
            minX = Math.min(minX, Math.max(spot.pos.x - sr, center.x - limit));
            minY = Math.min(minY, Math.max(spot.pos.y - sr, center.y - limit));
            minZ = Math.min(minZ, Math.max(spot.pos.z - sr, center.z - limit));
            maxX = Math.max(maxX, Math.min(spot.pos.x + sr, center.x + limit));
            maxY = Math.max(maxY, Math.min(spot.pos.y + sr, center.y + limit));
            maxZ = Math.max(maxZ, Math.min(spot.pos.z + sr, center.z + limit));
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private record State(List<ScorchRenderer.Submit> patches) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            // With the game's other translucent shapes, before the particles.
            if (collector.order(0) instanceof SubmitNodeCollection features) {
                this.patches.forEach(features.translucentCustomGeometry::submit);
            }
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}). */
    public static void extract(ParticlesRenderState particles, Frustum frustum, Camera camera, float partialTick) {
        if (PATCHES.isEmpty() || !BoomConfig.get().enabled || !BoomConfig.get().scorchedGround) {
            return;
        }
        Vec3 eye = camera.position();
        boolean forPack = IrisCompat.drawsScorch();
        List<ScorchRenderer.Submit> drawn = new ArrayList<>(PATCHES.size());
        ClientLevel level = Minecraft.getInstance().level;
        for (Patch patch : PATCHES) {
            // As soon as it is ready, not only on the next tick.
            if (level != null && patch.baking != null && patch.baking.isDone()) {
                adopt(level, patch);
            }
            draw(drawn, patch, frustum, eye, forPack, partialTick);
            for (Patch other : patch.swallowed) {
                draw(drawn, other, frustum, eye, forPack, partialTick);
            }
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn));
        }
    }

    private static void draw(List<ScorchRenderer.Submit> drawn, Patch patch, Frustum frustum, Vec3 eye, boolean forPack, float partialTick) {
        if (patch.faces.isEmpty() || !frustum.isVisible(patch.bounds)) {
            return;
        }
        if (patch.forPack != forPack) {
            patch.forPack = forPack;
            patch.send();
        }
        float time = patch.age + partialTick;
        float left = patch.sootLeft(time);
        if (left > 0.01F) {
            drawn.add(new ScorchRenderer.Submit(patch.mesh, patch.origin.subtract(eye).toVector3f(), color(patch.sootColor, left),
                color(patch.emberColor, patch.hasActiveEmbers(time) ? patch.heat.strength() : 0.0F), time, patch.emberTicks));
        }
    }

    private static Vector4f color(int rgb, float alpha) {
        return new Vector4f((rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F, alpha);
    }

    static int patchCount() {
        return PATCHES.size();
    }

    static float patchRadius(int index) {
        return PATCHES.get(index).radius;
    }

    static int patchBakeWait(int index) {
        return PATCHES.get(index).bakeWait;
    }

    static int patchSwallowedCount(int index) {
        return PATCHES.get(index).swallowed.size();
    }

    /** What the next bake of a mark goes by. */
    static Blast patchBlast(int index) {
        Patch patch = PATCHES.get(index);
        double minSpotY = patch.spots.stream().mapToDouble(spot -> spot.pos.y).min().orElse(patch.center.y);
        return new Blast(patch.center, patch.radius, reach(patch.radius), patch.seed, List.copyOf(patch.spots), Math.min(minSpotY, patch.center.y));
    }

    static void waitForTest(int index, int ticks) {
        Patch patch = PATCHES.get(index);
        patch.waited += ticks;
        patch.bakeWait = Math.max(patch.bakeWait - ticks, 1);
    }

    static int patchSpotCount(int index) {
        return PATCHES.get(index).spots.size();
    }

    static AABB patchBounds(int index) {
        return PATCHES.get(index).bounds;
    }

    static void agePatchForTest(int index, float age, boolean baked) {
        Patch patch = PATCHES.get(index);
        patch.age = age;
        patch.baked = baked;
    }

    static float patchUrgency(int index) {
        return PATCHES.get(index).urgency();
    }

    static void nearGroundForTest(int index) {
        PATCHES.get(index).nearGround = true;
    }

    static void bakingForTest(int index) {
        PATCHES.get(index).baking = new CompletableFuture<>();
    }

    static void bakedForTest(int index, List<Face> faces) {
        Patch patch = PATCHES.get(index);
        patch.faces = new ArrayList<>(faces);
        patch.baked = true;
        patch.bakeWait = 0;
    }
}
