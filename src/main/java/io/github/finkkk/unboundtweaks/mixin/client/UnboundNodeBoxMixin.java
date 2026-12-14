package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.SableRenderCompat;
import me.moltea.unbound.client.render.NodeBox;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 修复 Unbound 的 {@link NodeBox#inFrame(BlockEntity)} 在未开光影时硬取主世界相机
 * （{@code gameRenderer.getMainCamera()}）对 Sable SubLevel 远端 Plot 坐标做视锥检测，
 * 导致物理化后的 Unbound 机器始终返回不可见并视觉隐身的问题。
 */
@Mixin(value = NodeBox.class, remap = false)
abstract class UnboundNodeBoxMixin {
    @Inject(method = "inFrame", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$allowSubLevelInFrame(BlockEntity blockEntity, CallbackInfoReturnable<Boolean> cir) {
        if (SableRenderCompat.isInSubLevel(blockEntity)) {
            cir.setReturnValue(true);
        }
    }
}
