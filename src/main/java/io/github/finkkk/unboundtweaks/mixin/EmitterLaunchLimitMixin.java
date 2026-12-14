package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.StationManager;
import java.util.UUID;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.emitter.EmitterWork;
import me.moltea.unbound.space.emitter.OrbitalHeartBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截地面轨道发射台的材料投入与发射建站流程：
 * 当开启“全服每名玩家限建 1 座太空站”且操作者非 OP、名下已在全服任意星球拥有空间站时，
 * 在消耗任何材料或发射前立即拦截并给出鼓励团队共建的提示。
 */
@Mixin(value = EmitterWork.class, remap = false)
abstract class EmitterLaunchLimitMixin {
    @Inject(method = "deposit", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitEmitterDeposit(
            ServerPlayer player,
            ServerLevel level,
            BlockPos pos,
            OrbitalHeartBlockEntity heart,
            SpaceMap.Body body,
            CallbackInfo ci
    ) {
        if (heart != null && (heart.station() == null || heart.station().isEmpty())) {
            UUID targetOwner = heart.owner() != null ? heart.owner() : player.getUUID();
            if (!StationManager.checkAndNotifySingleStationLimit(player, targetOwner)) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "launch", at = @At("HEAD"), cancellable = true)
    private static void unboundTweaks$limitEmitterLaunch(
            ServerPlayer player,
            ServerLevel level,
            BlockPos pos,
            OrbitalHeartBlockEntity heart,
            SpaceMap.Body body,
            CallbackInfo ci
    ) {
        if (heart != null && (heart.station() == null || heart.station().isEmpty())) {
            UUID targetOwner = heart.owner() != null ? heart.owner() : player.getUUID();
            if (!StationManager.checkAndNotifySingleStationLimit(player, targetOwner)) {
                ci.cancel();
            }
        }
    }
}
