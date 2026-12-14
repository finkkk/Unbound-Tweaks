package io.github.finkkk.unboundtweaks.space;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 持久化保存全服玩家太空站的现实时间续期记录（到期时间戳、已推送预警阶梯）
 * 以及离线玩家的到期强删待送达通知。
 * <p>
 * 挂载于主世界 {@code DimensionDataStorage}（{@code unboundtweaks_station_leases}），
 * 按现实 UTC 时间戳（{@link System#currentTimeMillis()}）计时，即使服务器关闭或目标区块未加载也会准确推进。
 */
public final class StationLeaseData extends SavedData {
    private static final String STORAGE_NAME = "unboundtweaks_station_leases";
    private static final String KEY_LEASES = "Leases";
    private static final String KEY_EXPIRES_AT = "ExpiresAt";
    private static final String KEY_WARN_STAGE = "WarnStage";
    private static final String KEY_OFFLINE_NOTICES = "OfflineExpiredNotices";
    private static final String KEY_STATION_ID = "StationId";
    private static final String KEY_STATION_NAME = "StationName";
    private static final String KEY_DELETED_AT = "DeletedAt";
    private static final int MAX_OFFLINE_NOTICES_PER_PLAYER = 16;

    private static final Factory<StationLeaseData> FACTORY =
            new Factory<>(StationLeaseData::new, StationLeaseData::load);

    private final Map<String, LeaseEntry> leases = new LinkedHashMap<>();
    private final Map<UUID, List<ExpiredNotice>> offlineNotices = new LinkedHashMap<>();

    public StationLeaseData() {}

    public static StationLeaseData of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, STORAGE_NAME);
    }

    public LeaseEntry get(String stationId) {
        if (stationId == null || stationId.isEmpty()) {
            return null;
        }
        return leases.get(stationId);
    }

    void removeMissing(Predicate<String> exists) {
        if (leases.keySet().removeIf(id -> !exists.test(id))) {
            setDirty();
        }
    }

    public void put(String stationId, long expiresAtMillis, int warnStage) {
        if (stationId == null || stationId.isEmpty()) {
            return;
        }
        LeaseEntry next = new LeaseEntry(expiresAtMillis, Math.max(0, warnStage));
        LeaseEntry prev = leases.put(stationId, next);
        if (!next.equals(prev)) {
            setDirty();
        }
    }

    public void updateWarnStage(String stationId, int warnStage) {
        LeaseEntry current = get(stationId);
        if (current != null && current.warnStage() != warnStage) {
            leases.put(stationId, new LeaseEntry(current.expiresAtMillis(), Math.max(0, warnStage)));
            setDirty();
        }
    }

    public boolean remove(String stationId) {
        if (stationId == null || stationId.isEmpty()) {
            return false;
        }
        if (leases.remove(stationId) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    public void addOfflineNotice(UUID playerId, String stationId, String stationName, long deletedAtMillis) {
        if (playerId == null || stationId == null || stationId.isEmpty()) {
            return;
        }
        List<ExpiredNotice> list = offlineNotices.computeIfAbsent(playerId, key -> new ArrayList<>());
        String safeName = (stationName == null || stationName.isBlank()) ? stationId : stationName;
        list.add(new ExpiredNotice(stationId, safeName, deletedAtMillis));
        while (list.size() > MAX_OFFLINE_NOTICES_PER_PLAYER) {
            list.remove(0);
        }
        setDirty();
    }

    public List<ExpiredNotice> drainOfflineNotices(UUID playerId) {
        if (playerId == null) {
            return List.of();
        }
        List<ExpiredNotice> removed = offlineNotices.remove(playerId);
        if (removed == null || removed.isEmpty()) {
            return List.of();
        }
        setDirty();
        return List.copyOf(removed);
    }

    private static StationLeaseData load(CompoundTag tag, HolderLookup.Provider registries) {
        StationLeaseData data = new StationLeaseData();
        CompoundTag leasesTag = tag.getCompound(KEY_LEASES);
        for (String stationId : leasesTag.getAllKeys()) {
            CompoundTag entryTag = leasesTag.getCompound(stationId);
            long expiresAt = entryTag.getLong(KEY_EXPIRES_AT);
            int warnStage = Math.max(0, entryTag.getInt(KEY_WARN_STAGE));
            if (expiresAt > 0L) {
                data.leases.put(stationId, new LeaseEntry(expiresAt, warnStage));
            }
        }
        CompoundTag noticesTag = tag.getCompound(KEY_OFFLINE_NOTICES);
        for (String uuidKey : noticesTag.getAllKeys()) {
            try {
                UUID playerId = UUID.fromString(uuidKey);
                ListTag listTag = noticesTag.getList(uuidKey, Tag.TAG_COMPOUND);
                if (!listTag.isEmpty()) {
                    List<ExpiredNotice> list = new ArrayList<>(Math.min(listTag.size(), MAX_OFFLINE_NOTICES_PER_PLAYER));
                    for (int i = 0; i < listTag.size() && list.size() < MAX_OFFLINE_NOTICES_PER_PLAYER; i++) {
                        CompoundTag item = listTag.getCompound(i);
                        String sid = item.getString(KEY_STATION_ID);
                        String sname = item.getString(KEY_STATION_NAME);
                        long deletedAt = item.getLong(KEY_DELETED_AT);
                        if (!sid.isEmpty()) {
                            list.add(new ExpiredNotice(sid, sname.isEmpty() ? sid : sname, deletedAt));
                        }
                    }
                    if (!list.isEmpty()) {
                        data.offlineNotices.put(playerId, list);
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // 跳过格式异常的旧键值。
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag leasesTag = new CompoundTag();
        for (Map.Entry<String, LeaseEntry> entry : leases.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.putLong(KEY_EXPIRES_AT, entry.getValue().expiresAtMillis());
            item.putInt(KEY_WARN_STAGE, entry.getValue().warnStage());
            leasesTag.put(entry.getKey(), item);
        }
        tag.put(KEY_LEASES, leasesTag);

        CompoundTag noticesTag = new CompoundTag();
        for (Map.Entry<UUID, List<ExpiredNotice>> entry : offlineNotices.entrySet()) {
            List<ExpiredNotice> list = entry.getValue();
            if (list == null || list.isEmpty()) {
                continue;
            }
            ListTag listTag = new ListTag();
            for (ExpiredNotice notice : list) {
                CompoundTag item = new CompoundTag();
                item.putString(KEY_STATION_ID, notice.stationId());
                item.putString(KEY_STATION_NAME, notice.stationName());
                item.putLong(KEY_DELETED_AT, notice.deletedAtMillis());
                listTag.add(item);
            }
            noticesTag.put(entry.getKey().toString(), listTag);
        }
        tag.put(KEY_OFFLINE_NOTICES, noticesTag);
        return tag;
    }

    public record LeaseEntry(long expiresAtMillis, int warnStage) {}

    public record ExpiredNotice(String stationId, String stationName, long deletedAtMillis) {}
}
