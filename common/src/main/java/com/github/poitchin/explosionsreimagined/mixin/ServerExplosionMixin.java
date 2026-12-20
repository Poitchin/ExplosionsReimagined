package com.github.poitchin.explosionsreimagined.mixin;

import com.github.poitchin.explosionsreimagined.BlastServer;
import com.github.poitchin.explosionsreimagined.blast.BlastShape;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Notes the blocks an explosion is about to break, for {@link BlastServer} to tell clients, and throws rubble. The high
 * priority puts it behind other mods: by then those that protect land have struck theirs from the list.
 */
@Mixin(value = ServerExplosion.class, priority = 2000)
public abstract class ServerExplosionMixin implements BlastServer.Recorder {
    @Shadow
    @Final
    private ServerLevel level;
    @Shadow
    @Final
    private Explosion.BlockInteraction blockInteraction;

    @Unique
    private BlastServer.Broken explosions_reimagined$broken = BlastServer.Broken.NOTHING;

    @Inject(method = "interactWithBlocks", at = @At("HEAD"))
    private void explosions_reimagined$noteBlocks(List<BlockPos> targetBlocks, CallbackInfo ci) {
        // Wind charges only flip levers and doors: nothing breaks.
        if (this.blockInteraction != Explosion.BlockInteraction.TRIGGER_BLOCK) {
            BlastShape.playGlassSounds(this.level, targetBlocks);
            BlastShape.throwRubble(this.level, (ServerExplosion) (Object) this, targetBlocks);
            // Sample after rubble so blocks already thrown as real falling blocks aren't also duplicated as client debris.
            this.explosions_reimagined$broken = BlastServer.sample(this.level, targetBlocks);
        }
    }

    @Override
    public BlastServer.Broken explosions_reimagined$broken() {
        return this.explosions_reimagined$broken;
    }
}
