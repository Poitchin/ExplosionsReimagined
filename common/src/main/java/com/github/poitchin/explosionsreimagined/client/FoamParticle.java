package com.github.poitchin.explosionsreimagined.client;

import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;

/**
 * A patch of white foam lying flat on the water: where spray fell back, or where a blast's gas came up. It drifts out a
 * little, spreads, and breaks up into lace before it is gone. Seen from above and from below.
 */
final class FoamParticle extends SingleQuadParticle {
    /** Distinct integer: ParticleLimit is a record, so equal values share a bucket in ParticleEngine. */
    private static final Optional<ParticleLimit> LIMIT = Optional.of(new ParticleLimit(1203));
    /** Over the water's top, so it isn't lost in it. */
    static final double LIFT = 0.02;
    /** The share of its life it stays whole before it starts to break up. */
    private static final float WHOLE = 0.25F;
    private static final Quaternionf UP = new Quaternionf().rotationX(-Mth.HALF_PI);
    private static final Quaternionf DOWN = new Quaternionf().rotationX(Mth.HALF_PI);

    private final int variant;
    private final float startSize;
    private final float endSize;
    private final Quaternionf up;
    private final Quaternionf down;
    private int lastFrame = -1;

    /**
     * @param surface the height of the water's top here
     * @param xd      how fast it drifts out, as does {@code zd}; it slows down
     */
    FoamParticle(ClientLevel level, double x, double surface, double z, double xd, double zd, int lifetime, float startSize, float endSize, int color) {
        super(level, x, surface + LIFT, z, Sprites.foam(0, 0));
        this.variant = this.random.nextInt(Sprites.VARIANTS);
        this.xd = xd;
        this.yd = 0.0;
        this.zd = zd;
        this.lifetime = lifetime;
        this.startSize = startSize;
        this.endSize = endSize;
        float turn = this.random.nextFloat() * Mth.TWO_PI;
        this.up = new Quaternionf(UP).rotateZ(turn);
        this.down = new Quaternionf(DOWN).rotateZ(turn);
        float shade = 0.9F + this.random.nextFloat() * 0.1F;
        this.setColor((color >> 16 & 0xFF) / 255.0F * shade, (color >> 8 & 0xFF) / 255.0F * shade, (color & 0xFF) / 255.0F * shade);
        this.look();
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        double nx = this.x + this.xd;
        double nz = this.z + this.zd;
        // It rides the water: where the water ends, against a bank or a wall, it stops.
        if (Solids.blocks(this.level, nx, this.y - LIFT - 0.05, nz, Solids.Medium.WATER) || Solids.at(this.level, nx, this.y + 0.1, nz)) {
            this.xd = 0.0;
            this.zd = 0.0;
        } else {
            this.setPos(nx, this.y, nz);
        }
        this.xd *= 0.9;
        this.zd *= 0.9;
        this.look();
    }

    private void look() {
        float worn = (float) this.age / Math.max(this.lifetime, 1);
        int frame = Math.clamp((int) ((worn - WHOLE) / (1.0F - WHOLE) * Sprites.FRAMES), 0, Sprites.FRAMES - 1);
        if (frame != this.lastFrame) {
            this.lastFrame = frame;
            this.setSprite(Sprites.foam(this.variant, frame));
        }
    }

    @Override
    public float getQuadSize(float partialTick) {
        float grown = 1.0F - (float) Math.exp(-0.06F * (this.age + partialTick));
        return Mth.lerp(grown, this.startSize, this.endSize);
    }

    /** Flat on the water, facing up and down, turned at random so patches side by side don't match. */
    @Override
    public void extract(QuadParticleRenderState state, Camera camera, float partialTick) {
        this.extractRotatedQuad(state, camera, this.up, partialTick);
        this.extractRotatedQuad(state, camera, this.down, partialTick);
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
