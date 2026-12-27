package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.particle.Particle;

/** The game's particle engine, which otherwise shows a new particle only from the next tick on. */
public interface ParticleEngineNow {
    /** Shows it from this very frame on. Not while particles tick. */
    void explosions_reimagined$addNow(Particle particle);
}
