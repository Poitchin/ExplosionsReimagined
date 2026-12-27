package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.BlastServer;
import com.github.poitchin.explosionsreimagined.network.BlastPayload;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ParticleGroupRenderState;
import net.minecraft.client.renderer.state.level.ParticlesRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Pieces of the blocks a blast broke (and of creepers, {@link CreeperParts}), thrown out tumbling: they bounce, come to rest and shrink away. Only on this
 * client and only to look at: nothing collides with them, and the real drops are vanilla's.
 */
public final class Debris {
    private static final int MAX_PIECES = 360;
    private static final int MAX_OTHERS = 120;
    private static final double GRAVITY = 0.055;
    private static final int SHRINK_TICKS = 12;
    private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();

    /** Draws one piece, about the origin and at full size. */
    interface Look {
        void submit(PoseStack pose, SubmitNodeCollector collector, int light);
    }

    static final class Piece {
        final Look look;
        final float scale;
        final int lifetime;
        final float axisX;
        final float axisY;
        final float axisZ;
        final int dustTicks;
        final int dust;
        double x;
        double y;
        double z;
        double xo;
        double yo;
        double zo;
        double xd;
        double yd;
        double zd;
        float angle;
        float oAngle;
        float spin;
        int age;
        boolean resting;
        boolean wet;
        /** How far its surface is from its middle, roughly. */
        final double half;
        /** How it is turned before it tumbles. */
        Quaternionf base = new Quaternionf();
        /** Half its size each way, for one that isn't a cube. */
        private @Nullable Vector3f sides;

        Piece(Look look, float scale, double half, int lifetime, RandomSource random, int dustTicks, int dust) {
            this.look = look;
            this.scale = scale;
            this.half = half;
            this.lifetime = lifetime;
            float ax = random.nextFloat() - 0.5F;
            float ay = random.nextFloat() - 0.5F;
            float az = random.nextFloat() - 0.5F;
            float length = Math.max(Mth.sqrt(ax * ax + ay * ay + az * az), 0.01F);
            this.axisX = ax / length;
            this.axisY = ay / length;
            this.axisZ = az / length;
            this.angle = random.nextFloat() * Mth.TWO_PI;
            this.oAngle = this.angle;
            this.spin = (0.25F + random.nextFloat() * 0.5F) * (random.nextBoolean() ? 1.0F : -1.0F);
            this.dustTicks = dustTicks;
            this.dust = dust;
        }

        void moveTo(double x, double y, double z) {
            this.x = this.xo = x;
            this.y = this.yo = y;
            this.z = this.zo = z;
        }

        /** Starts it turned like this instead of at random. */
        void standAs(Quaternionf rotation, Vector3f sides) {
            this.base = rotation;
            this.sides = sides;
            this.angle = 0.0F;
            this.oAngle = 0.0F;
        }

        Quaternionf rotation(float partialTick) {
            return new Quaternionf().rotationAxis(Mth.lerp(partialTick, this.oAngle, this.angle), this.axisX, this.axisY, this.axisZ).mul(this.base);
        }

        /** How far it reaches up and down as it is turned now, so that a long piece neither hovers nor sinks in where it lands. */
        double halfHeight() {
            return this.sides == null ? this.half : Debris.halfHeight(this.rotation(1.0F), this.sides);
        }
    }

    /** That of an ellipsoid with these half sizes: for a cube it is half its size however it is turned, as for pieces of blocks. */
    static double halfHeight(Quaternionf rotation, Vector3f sides) {
        Vector3f up = rotation.transformInverse(new Vector3f(0.0F, 1.0F, 0.0F));
        return up.mul(sides).length();
    }

    private static final List<Piece> PIECES = new ArrayList<>();

    private Debris() {
    }

    static void clear() {
        PIECES.clear();
    }

    /** Adds a piece of something other than a block. There is a little room kept for those when blocks have filled the rest. */
    static void add(Piece piece) {
        if (PIECES.size() < MAX_PIECES + MAX_OTHERS) {
            PIECES.add(piece);
        }
    }

    /** How many pieces to throw for one broken block, given the combined debris and particle scale (0..2.5). */
    static int piecesForBlock(RandomSource random, float amount) {
        return BlastEffects.count(random, 2.0F * amount);
    }

    /** Throws pieces of the blocks the server says broke. */
    static void launch(Minecraft minecraft, BlastPayload payload) {
        ClientLevel level = minecraft.level;
        Vec3 center = payload.center();
        double range = BlastServer.debrisRange(payload.radius());
        if (level == null || payload.positions().length == 0 || PIECES.size() >= MAX_PIECES
            || minecraft.gameRenderer.mainCamera().position().distanceToSqr(center) > range * range) {
            return;
        }
        float amount = BoomConfig.get().debris * BoomConfig.particleShare(minecraft);
        if (amount <= 0.0F) {
            return;
        }
        RandomSource random = level.getRandom();
        BlockModelResolver resolver = new BlockModelResolver(minecraft.getModelManager());
        Map<BlockState, BlockModelRenderState> models = new HashMap<>();
        for (int i = 0; i < payload.positions().length; i++) {
            BlockState state = Block.stateById(payload.states()[i]);
            if (state.getRenderShape() != RenderShape.MODEL) {
                continue;
            }
            // Snowy grass/podzol/mycelium has an untinted grey top that only looks right under snow.
            if (state.hasProperty(BlockStateProperties.SNOWY)) {
                state = state.setValue(BlockStateProperties.SNOWY, false);
            }
            BlockModelRenderState model = models.computeIfAbsent(state, s -> {
                BlockModelRenderState resolved = new BlockModelRenderState();
                resolver.update(resolved, s, CONTEXT);
                return resolved;
            });
            if (model.isEmpty()) {
                continue;
            }
            BlockPos pos = BlockPos.of(payload.positions()[i]);
            // Alternating lumps and chips, scaling from 0 up to 4 per block across the 0%..200% slider (and more on huge blasts).
            float radius = payload.radius();
            float bigScale = radius <= 8.0F ? 1.0F : Math.min(1.0F + (radius - 8.0F) * 0.05F, 2.0F);
            int count = piecesForBlock(random, Math.min(amount * bigScale, 2.5F));
            for (int piece = 0; piece < count; piece++) {
                if (PIECES.size() >= MAX_PIECES) {
                    return;
                }
                throwPiece(level, random, model, center, radius, pos, state, piece % 2 == 0);
            }
        }
    }

    private static void throwPiece(ClientLevel level, RandomSource random, BlockModelRenderState model, Vec3 center, float radius, BlockPos pos,
        BlockState state, boolean lump) {
        float chunkBoost = radius <= 8.0F ? 1.0F : Math.min(1.0F + (radius - 8.0F) * 0.02F, 1.6F);
        float size = (lump ? 0.28F + random.nextFloat() * 0.24F : 0.12F + random.nextFloat() * 0.14F) * chunkBoost;
        boolean trailing = lump && random.nextInt(radius >= Chain.BIG ? 2 : 3) == 0;
        int dust = trailing ? BlastEffects.mix(Ground.dust(level, pos, state), 0x8A7460, 0.7F) : 0;
        int dustTicks = trailing ? (radius <= 8.0F ? 10 : Math.min(10 + (int) ((radius - 8.0F) * 0.5F), 20)) : 0;
        int life = 50 + (radius > 8.0F ? Math.min((int) ((radius - 8.0F) * 1.2F), 25) : 0) + random.nextInt(60);
        Look look = (pose, collector, light) -> {
            pose.translate(-0.5F, -0.5F, -0.5F);
            model.submit(pose, collector, light, OverlayTexture.NO_OVERLAY, 0);
        };
        Piece piece = new Piece(look, size, size * 0.5, life, random, dustTicks, dust);
        piece.moveTo(pos.getX() + 0.25 + random.nextDouble() * 0.5, pos.getY() + 0.25 + random.nextDouble() * 0.5, pos.getZ() + 0.25 + random.nextDouble() * 0.5);

        Vec3 way = new Vec3(piece.x - center.x, piece.y - center.y, piece.z - center.z);
        double near = Math.clamp(1.0 - way.length() / (radius * 1.6), 0.25, 1.0);
        way = way.normalize();
        // What was under the charge can only leave by coming back up: the ground turns its push over.
        double up = way.y < 0.0 ? 0.25 - way.y * 0.75 : way.y;
        double power = (0.35 + random.nextDouble() * 0.55) * near * Math.sqrt(radius / 4.0) * (lump ? 1.0 : 1.35);
        piece.xd = way.x * power + (random.nextDouble() - 0.5) * 0.18;
        piece.yd = up * power * 1.15 + 0.18 + random.nextDouble() * 0.22;
        piece.zd = way.z * power + (random.nextDouble() - 0.5) * 0.18;
        PIECES.add(piece);
    }

    static void tick(ClientLevel level) {
        for (Iterator<Piece> it = PIECES.iterator(); it.hasNext(); ) {
            Piece piece = it.next();
            piece.xo = piece.x;
            piece.yo = piece.y;
            piece.zo = piece.z;
            piece.oAngle = piece.angle;
            if (piece.age++ >= piece.lifetime) {
                it.remove();
                continue;
            }
            if (piece.resting) {
                // Until the ground under it goes (more TNT, or someone digs).
                piece.resting = Solids.at(level, piece.x, piece.y - piece.halfHeight() - 0.1, piece.z);
                continue;
            }
            move(level, piece);
            if (!piece.wet && piece.age <= piece.dustTicks) {
                Minecraft.getInstance().particleEngine.add(new PuffParticle(level, piece.x, piece.y, piece.z, piece.xd * 0.15, piece.yd * 0.15,
                    piece.zd * 0.15, 10 + level.getRandom().nextInt(12), 0.16F, 0.42F, 0.15F, 0.9, 0.0, piece.dust));
            }
        }
    }

    private static void move(ClientLevel level, Piece piece) {
        boolean wet = level.getFluidState(BlockPos.containing(piece.x, piece.y, piece.z)).is(FluidTags.WATER);
        if (wet != piece.wet) {
            piece.wet = wet;
            if (wet && piece.yd < -0.1) {
                splash(level, piece);
            }
        }
        if (wet) {
            // Water stops it fast, and it sinks slowly, shedding a bubble now and then.
            piece.xd *= 0.8;
            piece.yd = piece.yd * 0.8 - GRAVITY * 0.3;
            piece.zd *= 0.8;
            piece.spin *= 0.9F;
            if (level.getRandom().nextInt(4) == 0) {
                Minecraft.getInstance().particleEngine.createParticle(ParticleTypes.BUBBLE, piece.x, piece.y, piece.z, 0.0, 0.1, 0.0);
            }
        } else {
            piece.yd -= GRAVITY;
        }
        double half = piece.half;
        // Pieces start inside the blocks they come from, which may not have gone on this client yet.
        if (Solids.at(level, piece.x, piece.y, piece.z)) {
            if (piece.age > 8) {
                piece.age = piece.lifetime; // buried: never got out
                return;
            }
            piece.x += piece.xd;
            piece.y += piece.yd;
            piece.z += piece.zd;
            piece.angle += piece.spin;
            return;
        }
        if (Solids.at(level, piece.x + piece.xd + Math.signum(piece.xd) * half, piece.y, piece.z)) {
            piece.xd *= -0.35;
        } else {
            piece.x += piece.xd;
        }
        if (Solids.at(level, piece.x, piece.y, piece.z + piece.zd + Math.signum(piece.zd) * half)) {
            piece.zd *= -0.35;
        } else {
            piece.z += piece.zd;
        }
        double halfHeight = piece.halfHeight();
        double foot = piece.y + piece.yd + Math.signum(piece.yd) * halfHeight;
        if (Solids.at(level, piece.x, foot, piece.z)) {
            if (piece.yd < 0.0) {
                // Set it down on the surface rather than leave it hanging where the step began.
                for (int i = 0; i < 12 && !Solids.at(level, piece.x, piece.y - halfHeight - 0.05, piece.z); i++) {
                    piece.y -= 0.05;
                }
            }
            boolean settled = piece.yd < 0.0 && piece.yd > -0.22;
            piece.yd *= -0.35;
            piece.xd *= 0.6;
            piece.zd *= 0.6;
            piece.spin *= 0.55F;
            if (settled) {
                piece.resting = true;
                piece.xd = 0.0;
                piece.yd = 0.0;
                piece.zd = 0.0;
                return;
            }
        } else {
            piece.y += piece.yd;
        }
        piece.xd *= 0.985;
        piece.yd *= 0.985;
        piece.zd *= 0.985;
        piece.angle += piece.spin;
    }

    /** A piece hitting the water. */
    private static void splash(ClientLevel level, Piece piece) {
        RandomSource random = level.getRandom();
        for (int i = 0; i < 3 + (int) (piece.half * 16.0); i++) {
            Particle drop = Minecraft.getInstance().particleEngine.createParticle(ParticleTypes.SPLASH, piece.x, piece.y + 0.3, piece.z, 0.0, 0.0, 0.0);
            if (drop != null) {
                drop.setParticleSpeed((random.nextDouble() - 0.5) * 0.2, 0.15 + random.nextDouble() * 0.2, (random.nextDouble() - 0.5) * 0.2);
            }
        }
    }

    /** What to draw of one piece this frame, relative to the camera. */
    private record Drawn(Look look, float x, float y, float z, float scale, Quaternionf rotation, int light) {
    }

    private record State(List<Drawn> pieces) implements ParticleGroupRenderState {
        @Override
        public void submit(SubmitNodeCollector collector, CameraRenderState camera) {
            PoseStack pose = new PoseStack();
            for (Drawn piece : this.pieces) {
                pose.pushPose();
                pose.translate(piece.x, piece.y, piece.z);
                pose.rotate(piece.rotation);
                pose.scale(piece.scale, piece.scale, piece.scale);
                piece.look.submit(pose, collector, piece.light);
                pose.popPose();
            }
        }
    }

    /** Called with the particles ({@code ParticleEngineMixin}): the pieces are drawn along with them. */
    public static void extract(ParticlesRenderState particles, Frustum frustum, Camera camera, float partialTick) {
        ClientLevel level = Minecraft.getInstance().level;
        if (PIECES.isEmpty() || level == null) {
            return;
        }
        Vec3 eye = camera.position();
        List<Drawn> drawn = new ArrayList<>(PIECES.size());
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Piece piece : PIECES) {
            double x = Mth.lerp(partialTick, piece.xo, piece.x);
            double y = Mth.lerp(partialTick, piece.yo, piece.y);
            double z = Mth.lerp(partialTick, piece.zo, piece.z);
            if (!frustum.pointInFrustum(x, y, z)) {
                continue;
            }
            float shrink = Math.clamp((piece.lifetime - piece.age - partialTick) / SHRINK_TICKS, 0.0F, 1.0F);
            if (shrink <= 0.0F) {
                continue;
            }
            pos.set(x, y + 0.3, z);
            drawn.add(new Drawn(piece.look, (float) (x - eye.x), (float) (y - eye.y), (float) (z - eye.z), piece.scale * shrink, piece.rotation(partialTick),
                LightCoordsUtil.getLightCoords(level, pos)));
        }
        if (!drawn.isEmpty()) {
            particles.add(new State(drawn));
        }
    }

    static int count() {
        return PIECES.size();
    }
}
