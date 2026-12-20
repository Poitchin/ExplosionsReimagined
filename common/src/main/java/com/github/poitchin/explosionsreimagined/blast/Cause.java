package com.github.poitchin.explosionsreimagined.blast;

import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.block.Block;
import org.jspecify.annotations.Nullable;

/**
 * What set off an explosion, as far as is known. Clients choose by it how the blast looks and sounds.
 *
 * @param entity  what exploded: primed TNT, a creeper, a fireball
 * @param block   the block that exploded, for those that do so themselves: beds and respawn anchors
 * @param damage  the type of damage it does, for explosions from other mods that are neither
 * @param charged whether it was a charged creeper
 * @param fire    whether it leaves fire
 */
public record Cause(@Nullable EntityType<?> entity, @Nullable Block block, @Nullable Identifier damage, boolean charged, boolean fire) {
    public static final Cause UNKNOWN = new Cause(null, null, null, false, false);

    /** The block being blown up right now on this thread: the explosion itself isn't told. */
    private static final ThreadLocal<@Nullable Block> EXPLODING = new ThreadLocal<>();

    public static Cause of(@Nullable Entity source, @Nullable DamageSource damage, boolean fire) {
        return new Cause(source == null ? null : source.getType(), source == null ? EXPLODING.get() : null,
            damage == null ? null : damage.typeHolder().unwrapKey().map(ResourceKey::identifier).orElse(null), isCharged(source), fire);
    }

    /** From what a client can see by itself, on a server without the mod. */
    public static Cause seen(Entity source) {
        return new Cause(source.getType(), null, null, isCharged(source), false);
    }

    private static boolean isCharged(@Nullable Entity source) {
        return source instanceof Creeper creeper && creeper.isPowered();
    }

    /** Runs what blows up a block, so that the explosion it makes is known to come from that block. */
    public static <T> T byBlock(Block block, Supplier<T> explode) {
        Block before = EXPLODING.get();
        EXPLODING.set(block);
        try {
            return explode.get();
        } finally {
            if (before == null) {
                EXPLODING.remove();
            } else {
                EXPLODING.set(before);
            }
        }
    }

    public void write(FriendlyByteBuf buffer) {
        buffer.writeNullable(this.entity == null ? null : BuiltInRegistries.ENTITY_TYPE.getKey(this.entity), (out, id) -> out.writeIdentifier(id));
        buffer.writeNullable(this.block == null ? null : BuiltInRegistries.BLOCK.getKey(this.block), (out, id) -> out.writeIdentifier(id));
        buffer.writeNullable(this.damage, (out, id) -> out.writeIdentifier(id));
        buffer.writeBoolean(this.charged);
        buffer.writeBoolean(this.fire);
    }

    public static Cause read(FriendlyByteBuf buffer) {
        Identifier entity = buffer.readNullable(in -> in.readIdentifier());
        Identifier block = buffer.readNullable(in -> in.readIdentifier());
        return new Cause(
            entity == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(entity).orElse(null),
            block == null ? null : BuiltInRegistries.BLOCK.getOptional(block).orElse(null),
            buffer.readNullable(in -> in.readIdentifier()), buffer.readBoolean(), buffer.readBoolean());
    }
}
