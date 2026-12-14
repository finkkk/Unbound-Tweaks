package io.github.finkkk.unboundtweaks.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.finkkk.unboundtweaks.client.IrisBeamCompat;
import me.moltea.unbound.mc.render.Draw;
import net.minecraft.client.renderer.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在光影开启且处于世界渲染阶段时，将 Unbound 不写深度的光柱光晕、发射台光环/角柱光球、
 * 能量射线与力场光效交由 {@link IrisBeamCompat} 延后到后置阶段绘制，避免在 Iris 的
 * {@code deferred} 阶段被天空覆写或被 {@code gbuffers_spidereyes} 禁用混合。
 */
@Mixin(value = Draw.class, remap = false)
abstract class UnboundDrawMixin {
    @Inject(method = "custom", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$deferBeamGlowInShaders(
            PoseStack poseStack, RenderType type, Draw.Geometry geometry, CallbackInfo ci) {
        if (IrisBeamCompat.tryDefer(poseStack, type, geometry)) {
            ci.cancel();
        }
    }
}
