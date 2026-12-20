package com.github.poitchin.explosionsreimagined.client;

import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;

/** A burning fragment thrown out in an arc. Some trail smoke, drawing the streamers that reach out of a blast. */
final class EmberParticle extends SingleQuadParticle {
    /** Distinct integer: ParticleLimit is a record, so equal values share a bucket in ParticleEngine. */
    private static final Optional<ParticleLimit> LIMIT = Optional.of(new ParticleLimit(601));

    private final int trailTicks;
    private final float trailSize;
    private final float size;
    private final int smoke;
    private final Sprites.Flames flames;

    EmberParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, Identifier sprite,
        Sprites.Flames flames, int lifetime, float size, int trailTicks, float trailSize, int smoke) {
        super(level, x, y, z, Sprites.ember(sprite));
        this.flames = flames;
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        this.lifetime = lifetime;
        this.size = size;
        this.trailTicks = trailTicks;
        this.trailSize = trailSize;
        this.smoke = smoke;
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        boolean free = Solids.blocks(this.level, this.x, this.y, this.z, Solids.Medium.AIR);
        double nx = this.x + this.xd;
        double ny = this.y + this.yd;
        double nz = this.z + this.zd;
        boolean hit = !free && Solids.blocks(this.level, nx, ny, nz, Solids.Medium.AIR);
        if (this.age++ >= this.lifetime || hit) {
            if (hit && !Solids.at(this.level, nx, ny, nz)) {
                Minecraft.getInstance().particleEngine.createParticle(ParticleTypes.SPLASH, this.x, this.y + 0.1, this.z, 0.0, 0.1, 0.0);
            }
            this.remove();
            return;
        }
        this.setPos(nx, ny, nz);
        this.xd *= 0.97;
        this.yd = this.yd * 0.97 - 0.045;
        this.zd *= 0.97;
        if (this.age <= this.trailTicks) {
            float thick = this.trailSize * (1.0F - 0.6F * this.age / this.trailTicks);
            Minecraft.getInstance().particleEngine.add(new PuffParticle(this.level, this.x, this.y, this.z, this.xd * 0.1, this.yd * 0.1, this.zd * 0.1,
                this.flames, this.age < 4 ? 3 : 0, 16 + this.random.nextInt(16), 0.28F * thick, 0.62F * thick, 0.15F, 0.9, 0.002, this.smoke));
        }
    }

    @Override
    public float getQuadSize(float partialTick) {
        return this.size * Math.clamp((this.lifetime - this.age - partialTick) / 8.0F, 0.0F, 1.0F);
    }

    @Override
    protected int getLightCoords(float partialTick) {
        return 0xF000F0;
    }

    @Override
    protected SingleQuadParticle.Layer getLayer() {
        return SingleQuadParticle.Layer.OPAQUE;
    }

    @Override
    public Optional<ParticleLimit> getParticleLimit() {
        return LIMIT;
    }
}
