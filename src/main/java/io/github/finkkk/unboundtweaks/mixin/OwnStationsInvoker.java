package io.github.finkkk.unboundtweaks.mixin;

import java.util.List;
import java.util.function.Predicate;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 为远程空间站删除流程暴露 {@link OwnStations} 内部的拆解落盘与离线玩家疏散方法。
 */
@Mixin(value = OwnStations.class, remap = false)
public interface OwnStationsInvoker {
    @Invoker("dissolve")
    void unboundtweaks$dissolve(OwnStation station, List<String> undoParts);

    @Invoker("shelter")
    void unboundtweaks$shelter(MinecraftServer server, String stationId, Predicate<Vec3> match, GlobalPos target);

    @Invoker("reroute")
    void unboundtweaks$reroute(Predicate<GlobalPos> match, GlobalPos target);
}
