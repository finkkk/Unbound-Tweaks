package io.github.finkkk.unboundtweaks.space.physics;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;

public final class SablePlayerMoveGuard {
    private static final Map<ServerPlayer, Integer> ARRIVALS = new WeakHashMap<>();
    private static final int PROTECTION_TICKS = 20;
    private static final double MAX_MOVE_SQUARED = 1024.0 * 1024.0;

    private SablePlayerMoveGuard() {}

    static void arm(ServerPlayer player) {
        ARRIVALS.put(player, player.serverLevel().getServer().getTickCount());
    }

    public static boolean keepExemption(ServerPlayer player, double dx, double dy, double dz) {
        Integer arrived = ARRIVALS.get(player);
        if (arrived == null) {
            return true;
        }
        if (player.serverLevel().getServer().getTickCount() - arrived >= PROTECTION_TICKS) {
            ARRIVALS.remove(player);
            return true;
        }
        return dx * dx + dy * dy + dz * dz <= MAX_MOVE_SQUARED;
    }
}
