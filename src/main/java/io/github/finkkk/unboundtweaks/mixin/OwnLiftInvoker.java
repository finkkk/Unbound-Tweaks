package io.github.finkkk.unboundtweaks.mixin;

import java.util.List;
import me.moltea.unbound.space.station.own.OwnLift;
import me.moltea.unbound.space.station.own.OwnStation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 复用 Unbound 原生 {@link OwnLift} 的光束电梯乘员检测与状态清理。
 */
@Mixin(value = OwnLift.class, remap = false)
public interface OwnLiftInvoker {
    @Invoker("riders")
    static List<Component> unboundtweaks$riders(MinecraftServer server, OwnStation own) {
        throw new AssertionError();
    }

    @Invoker("forget")
    static void unboundtweaks$forget(ServerPlayer player) {
        throw new AssertionError();
    }
}
