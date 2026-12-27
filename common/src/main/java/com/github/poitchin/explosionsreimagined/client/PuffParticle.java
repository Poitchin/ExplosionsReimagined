package com.github.poitchin.explosionsreimagined.client;

import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.particles.ParticleLimit;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A billow of burning gas, smoke or dust. It may start as fire, glowing, and cools into smoke with the same outline;
 * smoke then frays away. Opaque pixels throughout, so billows overlap cleanly whatever order they are drawn in.
 */
class PuffParticle extends SingleQuadParticle {
    /** All puffs together. Past this new ones are dropped. */
    private static final Optional<ParticleLimit> LIMIT = Optional.of(new ParticleLimit(2200));
    private static final int FULL_BRIGHT = 0xF000F0;
    /** How long smoke keeps glowing from the fire it came out of, in ticks. */
    private static final float AFTERGLOW = 10.0F;
    /** The share of its smoke life a puff stays whole before it starts to fray. */
    private static final float WHOLE = 0.3F;

    /** When a puff starts to spread, in ticks. */
    private static final int SPREAD_AFTER = 6;

    final int variant;
    private final int fireTicks;
    private final Sprites.Flames flames;
    private final float startSize;
    private final float endSize;
    private final float growth;
    /** Its own shade of the smoke's colour, so that no two look quite alike. */
    private final float shade;
    private float smokeRed;
    private float smokeGreen;
    private float smokeBlue;
    private final double drag;
    private final double lift;
    private final float spin;
    private double rise;
    private double spreadX;
    private double spreadZ;
    private @Nullable Roll ring;
    private Solids.Medium medium = Solids.Medium.AIR;
    private int lastSpriteKey = Integer.MIN_VALUE;

    /**
     * @param flames    what its fire looks like
     * @param fireTicks how long it burns before it is smoke; 0 for smoke and dust
     * @param startSize half its width when new, in blocks; it grows toward {@code endSize}, fast at first
     * @param growth    how fast: the share of the way left that it grows each tick
     * @param drag      the share of its speed it keeps each tick
     * @param lift      added to its upward speed each tick
     * @param smoke     the smoke's colour, 0xRRGGBB
     */
    PuffParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, Sprites.Flames flames, int fireTicks, int lifetime,
        float startSize, float endSize, float growth, double drag, double lift, int smoke) {
        super(level, x, y, z, Sprites.puff(0, 0));
        this.variant = this.random.nextInt(Sprites.VARIANTS);
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        this.fireTicks = fireTicks;
        this.flames = flames;
        this.lifetime = lifetime;
        this.startSize = startSize;
        this.endSize = endSize;
        this.growth = growth;
        this.drag = drag;
        this.lift = lift;
        this.shade = 0.88F + this.random.nextFloat() * 0.24F;
        this.smoke(smoke);
        // The sprites are lit from above, so they lean rather than spin.
        this.roll = (this.random.nextFloat() - 0.5F) * 0.7F;
        this.oRoll = this.roll;
        this.spin = (this.random.nextFloat() - 0.5F) * 0.02F;
        this.look();
    }

    /** Smoke or dust that never burnt. */
    PuffParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd, int lifetime,
        float startSize, float endSize, float growth, double drag, double lift, int smoke) {
        this(level, x, y, z, xd, yd, zd, Sprites.USUAL, 0, lifetime, startSize, endSize, growth, drag, lift, smoke);
    }

    /** Makes it churned water or silt: it stays in the water and spreads along the surface instead of leaving it. */
    PuffParticle inWater() {
        this.medium = Solids.Medium.WATER;
        return this;
    }

    /**
     * Gives the puff a buoyant upward drift speed that survives strong initial blast drag and eases off as the smoke
     * cools, so a fireball lifts into its own rising plume instead of stalling on the ground.
     */
    PuffParticle buoyant(double rise) {
        this.rise = rise;
        return this;
    }

    /** Pushes the puff outward a little each tick once the blast itself has let go of it, so the top of a tall plume widens. */
    PuffParticle spreading(double x, double z) {
        this.spreadX = x;
        this.spreadZ = z;
        return this;
    }

    /** Lets the puff turn with the rest of its fireball. Null for one that doesn't roll. */
    PuffParticle rolling(@Nullable Roll ring) {
        this.ring = ring;
        return this;
    }

    static double nextVerticalSpeed(double yd, double drag, double rise, int age, int lifetime) {
        if (rise > 0.0) {
            float hot = Math.clamp(1.0F - (float) age / Math.max(lifetime, 1), 0.0F, 1.0F);
            double target = rise * (0.25 + 0.75 * hot);
            return target + (yd - target) * drag;
        }
        return yd * drag;
    }

    @Override
    public void tick() {
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;
        this.oRoll = this.roll;
        if (this.age++ >= this.lifetime) {
            this.remove();
            return;
        }
        if (this.rise <= 0.0) {
            this.yd += this.lift;
        }
        if (this.age > SPREAD_AFTER) {
            this.xd += this.spreadX;
            this.zd += this.spreadZ;
        }
        this.drift();
        this.xd *= this.drag;
        this.yd = nextVerticalSpeed(this.yd, this.drag, this.rise, this.age, this.lifetime);
        this.zd *= this.drag;
        this.roll += this.spin;
        this.look();
    }

    /** Where the air round it takes it in this tick, on top of its own speed. */
    protected Vec3 carried(double x, double y, double z) {
        return this.ring == null ? Vec3.ZERO : this.ring.carry(x, y, z, this.age);
    }

    /** Moves one axis at a time, so smoke spreads along a ceiling or wall instead of sticking to it. */
    protected void drift() {
        double nx = this.x;
        double ny = this.y;
        double nz = this.z;
        Vec3 carried = this.carried(nx, ny, nz);
        double mx = this.xd + carried.x;
        double my = this.yd + carried.y;
        double mz = this.zd + carried.z;
        // What starts inside a block (the crater may not have opened on this client yet), or in the other medium, passes freely.
        boolean free = Solids.blocks(this.level, nx, ny, nz, this.medium);
        if (free || !Solids.blocks(this.level, nx + mx, ny, nz, this.medium)) {
            nx += mx;
        } else {
            this.xd *= -0.2;
        }
        if (free || !Solids.blocks(this.level, nx, ny + my, nz, this.medium)) {
            ny += my;
        } else {
            // What can't go up or down goes sideways.
            double push = Math.abs(my) * 0.6;
            double angle = this.random.nextDouble() * Math.PI * 2.0;
            this.xd += Math.cos(angle) * push;
            this.zd += Math.sin(angle) * push;
            this.yd = 0.0;
        }
        if (free || !Solids.blocks(this.level, nx, ny, nz + mz, this.medium)) {
            nz += mz;
        } else {
            this.zd *= -0.2;
        }
        this.setPos(nx, ny, nz);
    }

    /** Gives its smoke this colour, 0xRRGGBB. It shows from the next {@link #look} on. */
    protected final void smoke(int color) {
        this.smokeRed = Math.min((color >> 16 & 0xFF) / 255.0F * this.shade, 1.0F);
        this.smokeGreen = Math.min((color >> 8 & 0xFF) / 255.0F * this.shade, 1.0F);
        this.smokeBlue = Math.min((color & 0xFF) / 255.0F * this.shade, 1.0F);
    }

    /** The sprite and colour for its age. */
    protected final void look() {
        if (this.burns()) {
            int frame = Math.clamp(this.age * Sprites.FRAMES / this.fireTicks, 0, Sprites.FRAMES - 1);
            int key = ~frame;
            if (key != this.lastSpriteKey) {
                this.lastSpriteKey = key;
                this.setSprite(Sprites.fire(this.flames, this.variant, frame));
            }
            this.setColor(1.0F, 1.0F, 1.0F);
            return;
        }
        float worn = (float) (this.age - this.fireTicks) / Math.max(this.lifetime - this.fireTicks, 1);
        int frame = this.smokeFrame(worn);
        if (frame != this.lastSpriteKey) {
            this.lastSpriteKey = frame;
            this.setSprite(this.sprite(this.variant, frame));
        }
        float shade = this.shadeScale();
        float lift = fadeLift(worn);
        float baseR = Math.min(this.smokeRed * shade, 1.0F);
        float baseG = Math.min(this.smokeGreen * shade, 1.0F);
        float baseB = Math.min(this.smokeBlue * shade, 1.0F);
        float r = Mth.lerp(lift, baseR, Math.max(baseR, 0.72F));
        float g = Mth.lerp(lift, baseG, Math.max(baseG, 0.72F));
        float b = Mth.lerp(lift, baseB, Math.max(baseB, 0.72F));
        float glow = this.glow(0.0F);
        if (glow > 0.0F) {
            // Brief bright ember boost on the first ticks after fireTicks so the handoff to smoke feels seamless.
            float hot = 1.0F + 0.55F * glow * glow;
            r = Mth.lerp(glow, r, Math.min((this.flames.glow() >> 16 & 0xFF) / 255.0F * hot, 1.0F));
            g = Mth.lerp(glow, g, Math.min((this.flames.glow() >> 8 & 0xFF) / 255.0F * hot, 1.0F));
            b = Mth.lerp(glow, b, Math.min((this.flames.glow() & 0xFF) / 255.0F * hot, 1.0F));
        }
        this.setColor(r, g, b);
    }

    /** Clears the cached frame key so a subclass can re-select its sprite after finishing setup. */
    protected final void resetSprite() {
        this.lastSpriteKey = Integer.MIN_VALUE;
        this.look();
    }

    /** Which smoke sprite frame to show for {@code worn} in 0..1. */
    protected int smokeFrame(float worn) {
        return Math.clamp((int) ((worn - WHOLE) / (1.0F - WHOLE) * Sprites.FRAMES), 0, Sprites.FRAMES - 1);
    }

    /** Whether it is where it can burn, for as long as it has fire. */
    protected boolean alight() {
        return true;
    }

    private boolean burns() {
        return this.age < this.fireTicks && this.alight();
    }

    /** Extra brightness modulation for smoke (used by mushroom cloud caps for top/underside shading). */
    protected float shadeScale() {
        return 1.0F;
    }

    /** How much dark smoke lightens toward airy grey as it thins out over the end of its life, 0..0.42. */
    static float fadeLift(float worn) {
        if (worn <= WHOLE) {
            return 0.0F;
        }
        float t = Math.clamp((worn - WHOLE) / (1.0F - WHOLE), 0.0F, 1.0F);
        return 0.42F * t * t;
    }

    /** Which sprite to show once it isn't burning. */
    protected TextureAtlasSprite sprite(int variant, int frame) {
        return Sprites.puff(variant, frame);
    }

    /** How much light it still has from the fire it was, 0..1. */
    private float glow(float partialTick) {
        if (this.fireTicks == 0 || !this.alight()) {
            return 0.0F;
        }
        return Math.clamp(1.0F - (this.age + partialTick - this.fireTicks) / AFTERGLOW, 0.0F, 1.0F);
    }

    /** Gentle size taper over the last 20% of life so final wisps vanish smoothly. */
    protected final float endTaper(float partialTick) {
        float left = Math.clamp((this.lifetime - this.age - partialTick) / Math.max(this.lifetime * 0.2F, 4.0F), 0.0F, 1.0F);
        return 0.74F + 0.26F * left;
    }

    @Override
    public float getQuadSize(float partialTick) {
        float grown = 1.0F - (float) Math.exp(-this.growth * (this.age + partialTick));
        return Mth.lerp(grown, this.startSize, this.endSize) * this.endTaper(partialTick);
    }

    @Override
    protected int getLightCoords(float partialTick) {
        if (this.burns()) {
            return FULL_BRIGHT;
        }
        int light = super.getLightCoords(partialTick);
        int glow = (int) (this.glow(partialTick) * 15.0F);
        return LightCoordsUtil.pack(Math.max(LightCoordsUtil.block(light), glow), LightCoordsUtil.sky(light));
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
