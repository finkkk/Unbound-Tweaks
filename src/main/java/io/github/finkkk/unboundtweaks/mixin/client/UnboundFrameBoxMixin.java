package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.SableRenderCompat;
import me.moltea.unbound.client.render.FrameBox;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 修复 Unbound 的 {@link FrameBox} 在 Sable SubLevel 远端坐标下用主世界视锥错误剔除模型的问题。
 */
@Mixin(value = FrameBox.class, remap = false)
abstract class UnboundFrameBoxMixin {
    @Inject(method = "block", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$allowSubLevelBlock(
            ResourceLocation model,
            BlockPos pos,
            double maxY,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (SableRenderCompat.isInClientSubLevel(pos)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "sphere", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$allowSubLevelSphere(
            ResourceLocation model,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (SableRenderCompat.isInClientSubLevel(pos)) {
            cir.setReturnValue(true);
        }
    }
}
