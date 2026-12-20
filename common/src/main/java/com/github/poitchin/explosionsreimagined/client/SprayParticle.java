package com.github.poitchin.explosionsreimagined.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.particles.ParticleTypes;

/**
 * Water thrown up by a blast under it: a white billow of spray that falls back, raining drops and thinning as it comes
 * down. Where it meets the water again it is gone into it, leaving foam; on land it just splashes.
 */
final class SprayParticle extends PuffParticle {
    /** How often a falling billow sheds a drop, per tick. */
    private final float rain;
    private final int color;
    /** Ticks it has been falling. */
    private int falling;

    SprayParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, int lifetime, float startSize, float endSize, float growth,
        double drag, double gravity, int color, float rain) {
        super(level, x, y, z, xd, yd, zd, lifetime, startSize, endSize, growth, drag, -gravity, color);
        this.rain = rain;
        this.color = color;
    }

    @Override
    public void tick() {
        if (this.yd < 0.0 && !this.removed) {
            float size = this.getQuadSize(0.0F);
            double below = this.y + this.yd - size * 0.25;
            if (Solids.blocks(this.level, this.x, below, this.z, Solids.Medium.AIR)) {
                this.land(below, size);
                return;
            }
        }
        super.tick();
        if (this.yd < 0.0) {
            this.falling++;
        }
        if (this.yd < 0.05 && this.random.nextFloat() < this.rain) {
            float size = this.getQuadSize(0.0F);
            this.drop(this.x + (this.random.nextDouble() - 0.5) * size, this.y - size * 0.25, this.z + (this.random.nextDouble() - 0.5) * size,
                this.xd * 0.65, this.yd * 0.85, this.zd * 0.65);
        }
    }

    /** Into the water, leaving foam on it; or onto the ground. */
    private void land(double below, float size) {
        double top = Water.top(this.level, this.x, below, this.z);
        if (!Double.isNaN(top) && this.random.nextFloat() < 0.7F) {
            Minecraft.getInstance().particleEngine.add(new FoamParticle(this.level, this.x, top, this.z, this.xd * 0.4, this.zd * 0.4,
                40 + this.random.nextInt(40), size * 0.55F, size * 1.05F, this.color));
        }
        for (int i = 0; i < 2; i++) {
            this.drop(this.x, Double.isNaN(top) ? this.y : top + 0.1, this.z, (this.random.nextDouble() - 0.5) * 0.16, 0.14 + this.random.nextDouble() * 0.12,
                (this.random.nextDouble() - 0.5) * 0.16);
        }
        this.remove();
    }

    private void drop(double x, double y, double z, double xd, double yd, double zd) {
        Particle drop = Minecraft.getInstance().particleEngine.createParticle(ParticleTypes.SPLASH, x, y, z, 0.0, 0.0, 0.0);
        if (drop != null) {
            drop.setParticleSpeed(xd, yd, zd);
            drop.setLifetime(40);
            drop.scale(1.15F + this.random.nextFloat() * 0.55F);
        }
    }

    @Override
    protected TextureAtlasSprite sprite(int variant, int frame) {
        return Sprites.spray(variant, frame);
    }

    /** It rains itself away as it falls. */
    @Override
    public float getQuadSize(float partialTick) {
        return super.getQuadSize(partialTick) * Math.max(1.0F - (this.falling + partialTick * Math.signum(this.falling)) * 0.025F, 0.45F);
    }
}
