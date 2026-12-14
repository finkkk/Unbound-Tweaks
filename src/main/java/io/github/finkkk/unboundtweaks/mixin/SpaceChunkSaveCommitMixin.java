package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.SpaceChunkSaveFix;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class SpaceChunkSaveCommitMixin {
    @Shadow @Final private ServerLevel level;

    @Inject(method = "save", at = @At("RETURN"))
    private void unboundtweaks$clearSaveMark(ChunkAccess chunk, CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && chunk instanceof LevelChunk) {
            SpaceChunkSaveFix.onSaveQueued(level, chunk.getPos());
        }
    }
}
