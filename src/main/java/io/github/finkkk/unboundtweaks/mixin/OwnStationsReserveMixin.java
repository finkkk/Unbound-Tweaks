package io.github.finkkk.unboundtweaks.mixin;

import io.github.finkkk.unboundtweaks.space.StationLeaseManager;
import io.github.finkkk.unboundtweaks.space.StationManager;
import io.github.finkkk.unboundtweaks.space.StationResidueCleaner;
import io.github.finkkk.unboundtweaks.space.StationDeleter;
import java.util.List;
import java.util.UUID;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 挂接 Unbound 玩家太空站核心生命周期（{@link OwnStations}）：
 * <ol>
 *   <li>{@code reserve} 入口兜底校验“全服每名普通玩家限建 1 座太空站（OP 豁免）”；</li>
 *   <li>{@code reserve} 创建成功后立即分配初始现实时间期限并发送提醒；</li>
 *   <li>{@code dissolve} 整站拆解（涵盖 Unbound 官方拆解与本模组远程/到期删除）后自动登记防遗留全域清扫；</li>
 *   <li>{@code taken} 在目标槽位仍在执行防遗留清扫期间临时视为占用，防止在残骸清净前重建同槽位空间站导致叠层。</li>
 * </ol>
 */
@Mixin(value = OwnStations.class, remap = false)
abstract class OwnStationsReserveMixin {
    @Inject(method = "reserve", at = @At("HEAD"), cancellable = true)
    private void unboundTweaks$enforceSingleStationLimit(
            MinecraftServer server,
            UUID owner,
            String ownerName,
            SpaceMap.Body body,
            GlobalPos emitter,
            long createdAt,
            CallbackInfoReturnable<OwnStation> cir
    ) {
        if (server != null && owner != null && !StationManager.canReserveAnotherStation(server, owner)) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "reserve", at = @At("RETURN"))
    private void unboundTweaks$onStationReserved(
            MinecraftServer server,
            UUID owner,
            String ownerName,
            SpaceMap.Body body,
            GlobalPos emitter,
            long createdAt,
            CallbackInfoReturnable<OwnStation> cir
    ) {
        OwnStation created = cir.getReturnValue();
        if (created != null && server != null) {
            StationLeaseManager.onStationCreated(server, created);
        }
    }

    @Inject(method = "dissolve", at = @At("TAIL"))
    private void unboundTweaks$onStationDissolved(OwnStation station, List<String> undoParts, CallbackInfo ci) {
        if (station == null) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null) {
            StationResidueCleaner.scheduleAfterDissolve(server, station, null);
        }
    }

    @Inject(method = "taken", at = @At("RETURN"), cancellable = true)
    private void unboundTweaks$lockSlotDuringResidueCleanup(String body, int slot, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() || body == null) {
            return;
        }
        String id = OwnStation.id(body, slot);
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        // The original station can be gone while a remote deletion still owns the slot's cleanup work.
        if (StationResidueCleaner.isCleaning(id) || (server != null && server.isSameThread() && StationDeleter.isDeleting(server, id))) {
            cir.setReturnValue(true);
        }
    }
}
