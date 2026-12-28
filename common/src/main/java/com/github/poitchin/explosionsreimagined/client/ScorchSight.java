package com.github.poitchin.explosionsreimagined.client;

import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * What a blast's fireball can see around it, for {@link Scorch}: a small copy of which blocks are in the way, and how
 * much of the fireball a point has in view. The fireball has a size, so things in the way cast soft-edged shadows that
 * widen with distance, and soot closes in again behind low ones.
 */
final class ScorchSight {
    private static final double END = 1.0 - 1.0E-4;
    private static final int[][] ESCAPE = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};

    private final int minX;
    private final int minY;
    private final int minZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    /** The part of each block's height that is solid, in sixteenths: none where top is 0. */
    private final byte[] bottom;
    private final byte[] top;
    private final boolean[] whole;
    private final boolean[] wet;
    private Vec3[] sources = {};
    /** Additional smaller fireballs for sub-blasts merged into one chain mark. */
    private Vec3[][] spotSources = {};

    ScorchSight(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.sizeX = maxX - minX + 1;
        this.sizeY = maxY - minY + 1;
        this.sizeZ = maxZ - minZ + 1;
        this.bottom = new byte[this.sizeX * this.sizeY * this.sizeZ];
        this.top = new byte[this.bottom.length];
        this.whole = new boolean[this.bottom.length];
        this.wet = new boolean[this.bottom.length];
    }

    private int index(int x, int y, int z) {
        int ix = x - this.minX;
        int iy = y - this.minY;
        int iz = z - this.minZ;
        if (ix < 0 || iy < 0 || iz < 0 || ix >= this.sizeX || iy >= this.sizeY || iz >= this.sizeZ) {
            return -1;
        }
        return (ix * this.sizeZ + iz) * this.sizeY + iy;
    }

    void wholeBlock(int x, int y, int z) {
        int i = this.index(x, y, z);
        if (i >= 0) {
            this.whole[i] = true;
            this.top[i] = 16;
        }
    }

    /** One that isn't whole, but in the way between these heights. Stairs are in the way all the way up, yet not whole. */
    void block(int x, int y, int z, double from, double to) {
        int i = this.index(x, y, z);
        if (i >= 0) {
            this.bottom[i] = (byte) Math.round(from * 16.0);
            this.top[i] = (byte) Math.round(to * 16.0);
        }
    }

    void fluid(int x, int y, int z) {
        int i = this.index(x, y, z);
        if (i >= 0) {
            this.wet[i] = true;
        }
    }

    /** Whether soot can land on a side facing this block: known, and not under water or lava. */
    boolean dry(int x, int y, int z) {
        int i = this.index(x, y, z);
        return i >= 0 && !this.wet[i];
    }

    /** Whether a whole block is here. Outside the copied area, false. */
    boolean whole(int x, int y, int z) {
        int i = this.index(x, y, z);
        return i >= 0 && this.whole[i];
    }

    /** Spreads the points soot flies from over the fireball, keeping to those in the open. */
    void fireball(Vec3 center, float radius) {
        this.sources = this.spread(center, radius);
        this.spotSources = new Vec3[0][];
    }

    /** As {@link #fireball(Vec3, float)}, with extra origins for a merged chain's spaced sub-blasts. */
    void fireball(Vec3 center, float radius, List<Vec3> spots) {
        this.sources = this.spread(center, radius);
        if (spots.size() <= 1) {
            this.spotSources = new Vec3[0][];
            return;
        }
        this.spotSources = new Vec3[spots.size()][];
        for (int i = 0; i < spots.size(); i++) {
            Vec3 open = this.open(spots.get(i), Math.min(radius, 6.0F));
            Vec3 eye = this.reachable(open, open.add(0.0, 0.8, 0.0));
            Vec3 high = this.reachable(eye, eye.add(0.0, 1.2, 0.0));
            this.spotSources[i] = high.equals(eye) ? new Vec3[] {eye} : new Vec3[] {eye, high};
        }
    }

    private Vec3[] spread(Vec3 center, float radius) {
        double lift = Math.clamp(radius * 0.35, 0.5, 1.8);
        Vec3 start = this.open(center, radius);
        Vec3 eye = this.reachable(start, start.add(0.0, lift, 0.0));
        double wide = Math.clamp(radius * 0.2, 0.4, 2.2);
        double high = Math.clamp(radius * 0.4, 0.6, 3.5);
        return new Vec3[] {
            eye,
            this.reachable(eye, eye.add(wide, 0.0, wide * 0.4)),
            this.reachable(eye, eye.add(-wide * 0.4, 0.0, wide)),
            this.reachable(eye, eye.add(-wide, 0.0, -wide * 0.4)),
            this.reachable(eye, eye.add(wide * 0.4, 0.0, -wide)),
            this.reachable(eye, eye.add(0.0, high, 0.0))
        };
    }

    /** Open air at or near {@code center}: climbs out of the ground first, and steps sideways or down if buried under a roof. */
    private Vec3 open(Vec3 center, float radius) {
        Vec3 start = center;
        for (double up = 0.5; up <= radius && this.solid(start.x, start.y, start.z); up += 0.5) {
            start = center.add(0.0, up, 0.0);
        }
        if (!this.solid(start.x, start.y, start.z)) {
            return start;
        }
        double limit = Math.min(radius, 8.0);
        for (double dist = 0.5; dist <= limit; dist += 0.5) {
            for (int[] dir : ESCAPE) {
                double x = center.x + dir[0] * dist;
                double y = center.y + dir[1] * dist;
                double z = center.z + dir[2] * dist;
                if (!this.solid(x, y, z)) {
                    return new Vec3(x, y, z);
                }
            }
        }
        return start;
    }

    /** The furthest point toward {@code to} that is still in the open. */
    private Vec3 reachable(Vec3 from, Vec3 to) {
        Vec3 best = from;
        for (int i = 1; i <= 4; i++) {
            Vec3 at = from.lerp(to, i / 4.0);
            if (this.solid(at.x, at.y, at.z)) {
                break;
            }
            best = at;
        }
        return best;
    }

    private boolean solid(double x, double y, double z) {
        int by = Mth.floor(y);
        int i = this.index(Mth.floor(x), by, Mth.floor(z));
        double part = (y - by) * 16.0;
        return i >= 0 && this.top[i] > 0 && part >= this.bottom[i] && part <= this.top[i];
    }

    /** How much of the fireball is in view from here, 0 to 1. */
    float exposure(double x, double y, double z) {
        return this.exposureFrom(this.sources, x, y, z);
    }

    /** How much of the {@code spot}th sub-blast in a chain is in view from here, 0 to 1. */
    float spotExposure(int spot, double x, double y, double z) {
        return this.exposureFrom(this.spotSources[spot], x, y, z);
    }

    private float exposureFrom(Vec3[] origins, double x, double y, double z) {
        int seen = 0;
        for (Vec3 source : origins) {
            if (this.clear(source.x, source.y, source.z, x, y, z)) {
                seen++;
            }
        }
        return origins.length == 0 ? 1.0F : (float) seen / origins.length;
    }

    /** Walks every block the line passes through, up to but not including one it only touches at its end. */
    private boolean clear(double fx, double fy, double fz, double tx, double ty, double tz) {
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        int x = Mth.floor(fx);
        int y = Mth.floor(fy);
        int z = Mth.floor(fz);
        int stepX = dx > 0.0 ? 1 : -1;
        int stepY = dy > 0.0 ? 1 : -1;
        int stepZ = dz > 0.0 ? 1 : -1;
        double perX = dx == 0.0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double perY = dy == 0.0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double perZ = dz == 0.0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double nextX = dx == 0.0 ? Double.POSITIVE_INFINITY : (dx > 0.0 ? x + 1 - fx : fx - x) * perX;
        double nextY = dy == 0.0 ? Double.POSITIVE_INFINITY : (dy > 0.0 ? y + 1 - fy : fy - y) * perY;
        double nextZ = dz == 0.0 ? Double.POSITIVE_INFINITY : (dz > 0.0 ? z + 1 - fz : fz - z) * perZ;
        double in = 0.0;
        while (in < END) {
            double out = Math.min(Math.min(nextX, nextY), Math.min(nextZ, 1.0));
            int i = this.index(x, y, z);
            if (i >= 0 && this.top[i] > 0 && out - in > 1.0E-6) {
                double y0 = (fy + dy * in - y) * 16.0;
                double y1 = (fy + dy * out - y) * 16.0;
                if (Math.max(y0, y1) > this.bottom[i] && Math.min(y0, y1) < this.top[i]) {
                    return false;
                }
            }
            in = out;
            if (nextX <= nextY && nextX <= nextZ) {
                x += stepX;
                nextX += perX;
            } else if (nextY <= nextZ) {
                y += stepY;
                nextY += perY;
            } else {
                z += stepZ;
                nextZ += perZ;
            }
        }
        return true;
    }
}
