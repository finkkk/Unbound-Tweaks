package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import me.moltea.unbound.space.station.own.StationStock;
import me.moltea.unbound.space.workshop.Workshop;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截 Unbound 0.18.0 新增的船舶工坊（Ship Workshop）拼装造船流程，
 * 在消耗任何拆解零件或建造费用之前校验每玩家星舰数量上限。
 */
@Mixin(value = Workshop.class, remap = false)
abstract class WorkshopBuildLimitMixin {
    @Inject(method = "build", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitWorkshopBuild(
            ServerPlayer player,
            ServerLevel level,
            StationStock stock,
            String designId,
            CallbackInfo ci
    ) {
        if (!ShipFleetManager.checkAndNotifyBuildLimit(player)) {
            ci.cancel();
        }
    }
}
