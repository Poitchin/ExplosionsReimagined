package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** A puff of the stem under a fireball, carried by its {@link Updraft}. It is dust at the foot, and takes on the colour of the smoke on the way up. */
final class StemPuff extends PuffParticle {
    private final Updraft updraft;
    private final int late;
    private final int dust;
    private final int cap;

    /** @param late how long after the stem began, in ticks */
    StemPuff(ClientLevel level, double x, double y, double z, Updraft updraft, int late, Sprites.Flames flames, int fireTicks, int lifetime, float size,
        int dust, int cap) {
        super(level, x, y, z, 0.0, 0.0, 0.0, flames, fireTicks, lifetime, size * 0.55F, size * 1.40F, 0.24F, 0.72, 0.0,
            MushroomCloud.stemColor(dust, cap, updraft.high(y)));
        this.updraft = updraft;
        this.late = late;
        this.dust = dust;
        this.cap = cap;
    }

    @Override
    protected Vec3 carried(double x, double y, double z) {
        Vec3 way = this.updraft.carry(x, y, z, this.late + this.age);
        this.smoke(MushroomCloud.stemColor(this.dust, this.cap, this.updraft.high(y)));
        return way;
    }
}
