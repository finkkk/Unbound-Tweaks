package io.github.finkkk.unboundtweaks.mixin.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import io.github.finkkk.unboundtweaks.client.IrisBeamCompat;
import io.github.finkkk.unboundtweaks.client.IrisSkyCompat;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在世界渲染前开启 Unbound 延后光效捕获窗口，并在 Unbound 的 {@code GameRendererMixin#unbound$overWorld}
 * （默认优先级 1000）之前执行：刷新被 Iris 逐缓冲混合污染的 GL 混合状态、在启用 TAAU 时将缩放后的世界
 * 深度缓冲拉伸回全屏，并刷出延后的光柱/光晕批次。
 */
@Mixin(value = GameRenderer.class, priority = 900)
abstract class GameRendererOverWorldPreMixin {
    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
                    shift = At.Shift.BEFORE
            )
    )
    private void unboundTweaks$beforeRenderLevel(DeltaTracker deltaTracker, CallbackInfo ci) {
        IrisBeamCompat.beginLevelRender();
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void unboundTweaks$beforeOverWorld(DeltaTracker deltaTracker, CallbackInfo ci) {
        IrisBeamCompat.endLevelRender();
        RenderTarget mainTarget = Minecraft.getInstance().getMainRenderTarget();
        IrisSkyCompat.beginOverWorldPass(mainTarget);
        IrisBeamCompat.flushOverWorld(mainTarget);
    }
}
