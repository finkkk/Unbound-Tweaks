package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.SpaceChunkSaveFix;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 追踪太空/隔离维度中任意“非空气 -> 空气”方块移除（涵盖玩家手敲、Unbound 原生拆解与防遗留清扫器），
 * 防止该区块变空后被 Unbound {@code SpaceChunkMapMixin} 跳过写盘导致旧方块从磁盘复活。
 */
@Mixin(LevelChunk.class)
abstract class SpaceClearedChunkTrackMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void unboundTweaks$trackClearedSpaceChunk(
            BlockPos pos,
            BlockState state,
            boolean isMoving,
            CallbackInfoReturnable<BlockState> cir
    ) {
        BlockState previous = cir.getReturnValue();
        if (previous != null && !previous.isAir() && state.isAir()) {
            LevelChunk self = (LevelChunk) (Object) this;
            SpaceChunkSaveFix.markCleared(self.getLevel(), self.getPos());
        }
    }
}
