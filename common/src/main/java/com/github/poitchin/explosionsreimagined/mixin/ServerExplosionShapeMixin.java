package com.github.poitchin.explosionsreimagined.mixin;

import com.github.poitchin.explosionsreimagined.blast.BlastShape;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.ServerExplosion;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Has {@link BlastShape} choose the blocks an explosion breaks. The low priority puts it ahead of other mods: those that
 * protect land on Fabric strike blocks from this same list, and a crater chosen after them would dig into the claim.
 */
@Mixin(value = ServerExplosion.class, priority = 100)
public abstract class ServerExplosionShapeMixin {
    @Shadow
    @Final
    private ServerLevel level;
    @Shadow
    @Final
    private Explosion.BlockInteraction blockInteraction;
    @Shadow
    @Final
    private ExplosionDamageCalculator damageCalculator;

    @Unique
    private @Nullable LongSet explosions_reimagined$fragile;

    @ModifyReturnValue(method = "calculateExplodedPositions", at = @At("RETURN"))
    private List<BlockPos> explosions_reimagined$shape(List<BlockPos> vanilla) {
        if (this.blockInteraction == Explosion.BlockInteraction.KEEP || this.blockInteraction == Explosion.BlockInteraction.TRIGGER_BLOCK) {
            return vanilla;
        }
        BlastShape.Choice choice = BlastShape.choose(this.level, (ServerExplosion) (Object) this, this.damageCalculator, vanilla);
        this.explosions_reimagined$fragile = choice.fragile();
        return choice.blocks();
    }

    /** Distant windows shattered or leaves stripped outside the crater shouldn't catch fire from fiery blasts. */
    @ModifyVariable(method = "createFire", at = @At("HEAD"), argsOnly = true)
    private List<BlockPos> explosions_reimagined$spareFragileFromFire(List<BlockPos> targetBlocks) {
        LongSet fragile = this.explosions_reimagined$fragile;
        if (fragile == null || fragile.isEmpty()) {
            return targetBlocks;
        }
        return targetBlocks.stream().filter(pos -> !fragile.contains(pos.asLong())).toList();
    }
}
