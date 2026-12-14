package io.github.finkkk.unboundtweaks.mixin;

import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import me.moltea.unbound.space.station.own.ZeroGForge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 复用 Unbound 原生 {@link ZeroGForge#values} 查询零重力锻炉的加工剩余时间与成品状态。
 */
@Mixin(value = ZeroGForge.class, remap = false)
public interface ZeroGForgeInvoker {
    @Invoker("values")
    static int[] unboundtweaks$values(OwnStations stations, OwnStation own, long gameTime) {
        throw new AssertionError();
    }
}
