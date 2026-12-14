package io.github.finkkk.unboundtweaks.mixin;

import java.util.List;
import me.moltea.unbound.space.station.Station;
import me.moltea.unbound.space.station.own.OwnDismantle;
import me.moltea.unbound.space.station.own.OwnStation;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * 复用 Unbound 原生 {@link OwnDismantle} 的区域判定、站内玩家疏散与床铺重生点清理逻辑。
 */
@Mixin(value = OwnDismantle.class, remap = false)
public interface OwnDismantleInvoker {
    @Invoker("aboard")
    static List<ServerPlayer> unboundtweaks$aboard(MinecraftServer server, OwnStation own, Station stand) {
        throw new AssertionError();
    }

    @Invoker("refuge")
    static GlobalPos unboundtweaks$refuge(OwnStation own) {
        throw new AssertionError();
    }

    @Invoker("shelter")
    static void unboundtweaks$shelter(ServerPlayer player, GlobalPos refuge) {
        throw new AssertionError();
    }

    @Invoker("bunks")
    static void unboundtweaks$bunks(MinecraftServer server, OwnStation own, Station stand, BoundingBox box) {
        throw new AssertionError();
    }

    @Invoker("ours")
    static boolean unboundtweaks$ours(OwnStation own, Entity entity) {
        throw new AssertionError();
    }

    @Invoker("region")
    static AABB unboundtweaks$region(Station stand, BoundingBox box, boolean whole) {
        throw new AssertionError();
    }
}
