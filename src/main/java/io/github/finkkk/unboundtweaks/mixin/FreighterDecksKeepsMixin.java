package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.SpaceChunkSaveFix;
import me.moltea.unbound.space.freighter.FreighterDecks;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 配合 {@link SpaceChunkSaveFix}：对已被清空过方块的太空维度区块放行写盘，
 * 使 Unbound {@code SpaceChunkMapMixin.unbound$skipEmptySpace} 不再跳过保存，从而彻底覆写磁盘上的旧残骸数据。
 */
@Mixin(value = FreighterDecks.class, remap = false)
abstract class FreighterDecksKeepsMixin {
    @Inject(method = "keeps", at = @At("RETURN"), cancellable = true)
    private static void unboundTweaks$keepClearedSpaceChunksForSave(
            Level level,
            ChunkPos pos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!cir.getReturnValueZ() && SpaceChunkSaveFix.mustSave(level, pos)) {
            cir.setReturnValue(true);
        }
    }
}
