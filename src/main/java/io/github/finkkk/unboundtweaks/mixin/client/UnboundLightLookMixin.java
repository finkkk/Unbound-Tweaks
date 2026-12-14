package io.github.finkkk.unboundtweaks.mixin.client;

import io.github.finkkk.unboundtweaks.client.ClientTweaksConfig;
import me.moltea.unbound.mc.render.LightLook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 保护 Minecraft 原版光照贴图右下角 {@code (15, 15)}（{@code LightTexture.FULL_BRIGHT}）全亮像素，
 * 避免 Unbound 的 {@link LightLook#pixel(int, int, int)} 在阴雨、雷暴、夜晚或世界事件期间
 * 对该保留像素扣减天光色差，导致全游戏 UI 字体、背包/菜单物品图标及 JEI 图标整体发黄变暗。
 * <p>
 * 世界内 {@code 0..14} 格光照及各类天气、日食、星球与高光时刻的环境调色均原样保留。
 */
@Mixin(value = LightLook.class, remap = false)
abstract class UnboundLightLookMixin {
    @Inject(method = "pixel(III)I", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$preserveFullBrightPixel(
            int block, int sky, int rgba, CallbackInfoReturnable<Integer> cir) {
        if (block == 15 && sky == 15 && ClientTweaksConfig.options().preserveFullBrightLightmap()) {
            cir.setReturnValue(rgba);
        }
    }
}
