package com.github.poitchin.explosionsreimagined.client;

import com.github.poitchin.explosionsreimagined.BlastServer;
import com.github.poitchin.explosionsreimagined.blast.Cause;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * A creeper that blows itself up comes apart into head, body and legs, which fly along with the {@link Debris}. They
 * start out just as the creeper stood. It is still there on this client when word of its explosion arrives, so this
 * works on servers without the mod too.
 */
final class CreeperParts {
    private static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/entity/creeper/creeper.png");
    private static final String[] PARTS = {"head", "body", "right_hind_leg", "left_hind_leg", "right_front_leg", "left_front_leg"};
    /** How high above its feet the origin of an entity's model is, as the game draws it. */
    private static final float MODEL_TOP = 1.501F;
    private static final int SMOKE = 0x4A4F45;

    /** Those that came apart already: vanilla's packet and ours both tell of the same explosion. */
    private static final IntSet GONE = new IntOpenHashSet();

    private CreeperParts() {
    }

    static void clear() {
        GONE.clear();
    }

    /** @param cause what set the explosion off, or null if the server didn't say: then a creeper about to blow must be right there */
    static void launch(Minecraft minecraft, Vec3 center, float radius, @Nullable Cause cause) {
        ClientLevel level = minecraft.level;
        double range = BlastServer.debrisRange(radius);
        if (level == null || BoomConfig.get().debris <= 0.0F || minecraft.gameRenderer.mainCamera().position().distanceToSqr(center) > range * range) {
            return;
        }
        Creeper creeper = find(level, center, cause);
        if (creeper == null || !GONE.add(creeper.getId()) || creeper.isInvisible()) {
            return;
        }
        RandomSource random = level.getRandom();
        ModelPart root = minecraft.getEntityModels().bakeLayer(ModelLayers.CREEPER);
        RenderType renderType = RenderTypes.entityCutout(TEXTURE);
        for (String name : PARTS) {
            if (root.hasChild(name) && !root.getChild(name).isEmpty()) {
                throwPart(random, creeper, center, radius, root.getChild(name), name, renderType);
            }
        }
    }

    private static @Nullable Creeper find(ClientLevel level, Vec3 center, @Nullable Cause cause) {
        // Where it is drawn trails a little behind where the server has it.
        double reach = cause == null ? 0.75 : 1.5;
        return level.getEntitiesOfClass(Creeper.class, new AABB(center, center).inflate(reach),
                c -> !GONE.contains(c.getId()) && (cause == null ? c.getSwellDir() > 0 || c.isIgnited() : c.getType() == cause.entity()))
            .stream().min(Comparator.<Creeper>comparingInt(c -> -c.getSwellDir()).thenComparingDouble(c -> c.distanceToSqr(center))).orElse(null);
    }

    private static void throwPart(RandomSource random, Creeper creeper, Vec3 center, float radius, ModelPart part, String name, RenderType renderType) {
        boolean head = name.equals("head");
        boolean leg = name.endsWith("_leg");
        ModelPart.Cube cube = part.getRandomCube(random); // it has just the one
        Vector3f middle = new Vector3f(cube.minX + cube.maxX, cube.minY + cube.maxY, cube.minZ + cube.maxZ).div(32.0F);
        Vector3f half = new Vector3f(cube.maxX - cube.minX, cube.maxY - cube.minY, cube.maxZ - cube.minZ).div(32.0F).mul(creeper.getScale());
        Vector3f joint = new Vector3f(part.x, part.y, part.z).div(16.0F);

        // Models are upside down and back to front, and the head turns on its own.
        float bodyYaw = creeper.yBodyRot;
        Quaternionf standing = new Quaternionf().rotationY((180.0F - bodyYaw) * Mth.DEG_TO_RAD).rotateZ(Mth.PI);
        Vector3f place = new Vector3f(joint).sub(0.0F, MODEL_TOP, 0.0F);
        Quaternionf turned = new Quaternionf();
        if (head) {
            turned.rotationZYX(0.0F, Mth.wrapDegrees(creeper.getYHeadRot() - bodyYaw) * Mth.DEG_TO_RAD, creeper.getXRot() * Mth.DEG_TO_RAD);
        }
        place.add(turned.transform(new Vector3f(middle)));
        standing.transform(place).mul(creeper.getScale());

        Model.Simple model = new Model.Simple(part, texture -> renderType);
        Debris.Look look = (pose, collector, light) -> {
            pose.translate(-joint.x - middle.x, -joint.y - middle.y, -joint.z - middle.z);
            collector.submitModel(model, Unit.INSTANCE, pose, renderType, light, OverlayTexture.NO_OVERLAY, 0);
        };
        boolean trailing = head || random.nextInt(3) == 0;
        Debris.Piece piece = new Debris.Piece(look, creeper.getScale(), (half.x + half.y + half.z) / 3.0, 90 + random.nextInt(50), random, trailing ? 12 : 0,
            SMOKE);
        piece.standAs(standing.mul(turned), half);
        piece.moveTo(center.x + place.x, center.y + place.y, center.z + place.z);

        // The legs go the way they stood, the rest wherever. The head, on top, goes highest.
        double way = leg ? Math.atan2(place.z, place.x) + (random.nextDouble() - 0.5) * 1.2 : random.nextDouble() * Mth.TWO_PI;
        double power = Math.min(Math.sqrt(radius / 3.0), 1.6);
        double out = (leg ? 0.2 + random.nextDouble() * 0.22 : 0.1 + random.nextDouble() * 0.2) * power;
        piece.xd = Math.cos(way) * out;
        piece.yd = ((head ? 0.68 : leg ? 0.38 : 0.5) + random.nextDouble() * 0.2) * power;
        piece.zd = Math.sin(way) * out;
        Debris.add(piece);
    }
}
