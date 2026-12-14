package io.github.finkkk.unboundtweaks.space;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.aboard.Aboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * 让变空的太空区块覆盖磁盘上的旧方块。NeoForge 先发卸载事件，再调用区块保存，
 * 因此保留标记直到 {@code ChunkMap.save} 接受写入，或所属服务器停止。
 */
public final class SpaceChunkSaveFix {
    private static final Map<ServerLevel, Set<Long>> MUST_SAVE = new ConcurrentHashMap<>();

    private SpaceChunkSaveFix() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(SpaceChunkSaveFix::onServerStopped);
    }

    public static void markCleared(Level level, ChunkPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!SpaceMap.isSpace(level) && !Aboard.isolated(level)) {
            return;
        }
        MUST_SAVE.computeIfAbsent(serverLevel, key -> ConcurrentHashMap.newKeySet()).add(pos.toLong());
    }

    public static boolean mustSave(Level level, ChunkPos pos) {
        Set<Long> chunks = level instanceof ServerLevel serverLevel ? MUST_SAVE.get(serverLevel) : null;
        return chunks != null && chunks.contains(pos.toLong());
    }

    public static void onSaveQueued(ServerLevel level, ChunkPos pos) {
        Set<Long> chunks = MUST_SAVE.get(level);
        if (chunks != null) {
            chunks.remove(pos.toLong());
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        MUST_SAVE.keySet().removeIf(level -> level.getServer() == event.getServer());
    }
}
