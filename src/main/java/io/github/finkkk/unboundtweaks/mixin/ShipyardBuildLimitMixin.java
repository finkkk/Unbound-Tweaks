package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import me.moltea.unbound.space.yard.ShipyardBlockEntity;
import me.moltea.unbound.space.yard.ShipyardWork;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截造船厂的新建星舰与掠夺者战利品改装，在消耗任何材料或残骸前校验每玩家星舰数量上限。
 */
@Mixin(value = ShipyardWork.class, remap = false)
abstract class ShipyardBuildLimitMixin {
    @Inject(method = "build", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitShipyardBuild(
            ServerPlayer player,
            ShipyardBlockEntity yard,
            String formId,
            CallbackInfo ci
    ) {
        if (!ShipFleetManager.checkAndNotifyBuildLimit(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "refitTrophy", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitTrophyRefit(
            ServerPlayer player,
            ShipyardBlockEntity yard,
            CallbackInfo ci
    ) {
        if (!ShipFleetManager.checkAndNotifyBuildLimit(player)) {
            ci.cancel();
        }
    }
}
