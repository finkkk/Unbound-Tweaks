package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import me.moltea.unbound.mc.world.Levels;
import me.moltea.unbound.space.ShipTravel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 将 Unbound 从星球飞出大气层进入太空的高度偏移（原版固定为 {@code maxY + 96}）改为读取服务端配置项
 * {@code spaceExitHeightOffset}，同时自动同步影响飞船入轨、个人太空飞行、返航高度、HUD 与天空过渡。
 */
@Mixin(value = ShipTravel.class, remap = false)
abstract class ShipTravelExitHeightMixin {
    @Inject(method = "exitHeight", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$overrideExitHeight(Level level, CallbackInfoReturnable<Integer> cir) {
        int offset = TweaksConfig.options().spaceExitHeightOffset();
        if (offset != TweaksConfig.DEFAULT_SPACE_EXIT_HEIGHT_OFFSET) {
            cir.setReturnValue(Levels.maxY(level) + offset);
        }
    }
}
