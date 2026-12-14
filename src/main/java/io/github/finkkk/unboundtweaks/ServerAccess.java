package io.github.finkkk.unboundtweaks;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;

/**
 * 服务端权限校验、物品持有检测与按服隔离的玩家单调冷却表。
 * <p>
 * 供飞船损毁器、星舰管理终端与太空站管理终端共享，避免重复实现 OP 校验与限流状态清理。
 */
public final class ServerAccess {
    private ServerAccess() {}

    /** 判断指定玩家是否为具备 2 级以上权限且在 OP 名单中的服务器管理员。 */
    public static boolean isOperator(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        MinecraftServer server = player.serverLevel().getServer();
        return player.hasPermissions(2) && server.getPlayerList().isOp(player.getGameProfile());
    }

    /** 判断指令源是否具备管理配置权限（OP 玩家或 4 级控制台）。 */
    public static boolean canConfigure(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) {
            return source.hasPermission(2) && source.getServer().getPlayerList().isOp(player.getGameProfile());
        }
        return source.getEntity() == null && source.hasPermission(4);
    }

    /** 判断玩家主手、副手或背包中是否持有指定物品。 */
    public static boolean carriesItem(ServerPlayer player, Item item) {
        if (player == null || item == null) {
            return false;
        }
        if (player.getMainHandItem().is(item) || player.getOffhandItem().is(item)) {
            return true;
        }
        var inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(item)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按 {@link MinecraftServer} 实例隔离的单调时钟限流表，用于防止高频数据包刷屏。
     */
    public static final class Cooldowns {
        private final long intervalNanos;
        private final Map<MinecraftServer, Map<UUID, Long>> entries = new IdentityHashMap<>();

        public Cooldowns(long intervalNanos) {
            this.intervalNanos = Math.max(0L, intervalNanos);
        }

        public boolean tryAcquire(MinecraftServer server, UUID playerId, long nowNanos) {
            if (server == null || server.isStopped() || playerId == null) {
                return false;
            }
            synchronized (entries) {
                Map<UUID, Long> perPlayer = entries.computeIfAbsent(server, key -> new HashMap<>());
                Long previous = perPlayer.get(playerId);
                if (previous != null && nowNanos - previous < intervalNanos) {
                    return false;
                }
                perPlayer.put(playerId, nowNanos);
                return true;
            }
        }

        public void clearPlayer(ServerPlayer player) {
            if (player == null) {
                return;
            }
            MinecraftServer server = player.serverLevel().getServer();
            synchronized (entries) {
                Map<UUID, Long> perPlayer = entries.get(server);
                if (perPlayer != null) {
                    perPlayer.remove(player.getUUID());
                }
            }
        }

        public void clearServer(MinecraftServer server) {
            if (server == null) {
                return;
            }
            synchronized (entries) {
                entries.remove(server);
            }
        }
    }
}
