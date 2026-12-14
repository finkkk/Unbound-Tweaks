package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.IrisBeamCompat;
import io.github.finkkk.unboundtweaks.client.IrisSkyCompat;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 Unbound 的 {@code GameRendererMixin#unbound$overWorld}（默认优先级 1000）之后及 {@code renderLevel}
 * 返回时关闭后置天空/光柱渲染标记并清理残留缓冲，确保不影响后续阶段或其他模组的着色器选择。
 */
@Mixin(value = GameRenderer.class, priority = 1100)
abstract class GameRendererOverWorldPostMixin {
    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void unboundTweaks$afterOverWorld(DeltaTracker deltaTracker, CallbackInfo ci) {
        IrisSkyCompat.endOverWorldPass();
    }

    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void unboundTweaks$ensureOverWorldClosed(DeltaTracker deltaTracker, CallbackInfo ci) {
        IrisSkyCompat.endOverWorldPass();
        IrisBeamCompat.endFrame();
    }
}
