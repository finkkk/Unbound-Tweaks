package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * 持久化保存每位玩家通过“星舰扩容许可”或管理员指令获得的额外星舰额度（{@code bonusSlots}）。
 * <p>
 * 挂载在主世界 {@code DimensionDataStorage}（{@code unboundtweaks_ship_quotas}）中，
 * 自动随存档保存并在玩家死亡、跨维度传送或离线状态下保持完整一致。
 */
public final class ShipQuotaData extends SavedData {
    private static final String STORAGE_NAME = "unboundtweaks_ship_quotas";
    private static final String KEY_BONUS = "BonusSlots";
    private static final Factory<ShipQuotaData> FACTORY = new Factory<>(ShipQuotaData::new, ShipQuotaData::load);

    private final Map<UUID, Integer> bonusByPlayer = new HashMap<>();

    public ShipQuotaData() {}

    public static ShipQuotaData of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, STORAGE_NAME);
    }

    public int bonusSlots(UUID playerId) {
        if (playerId == null) {
            return 0;
        }
        return bonusByPlayer.getOrDefault(playerId, 0);
    }

    public int addBonusSlots(UUID playerId, int delta) {
        if (playerId == null) {
            return 0;
        }
        int next = Mth.clamp(bonusSlots(playerId) + delta, 0, TweaksConfig.MAX_SHIP_LIMIT);
        return setBonusSlots(playerId, next);
    }

    public int setBonusSlots(UUID playerId, int bonus) {
        if (playerId == null) {
            return 0;
        }
        int clamped = Mth.clamp(bonus, 0, TweaksConfig.MAX_SHIP_LIMIT);
        int previous = bonusSlots(playerId);
        if (clamped == 0) {
            if (bonusByPlayer.remove(playerId) != null) {
                setDirty();
            }
        } else if (previous != clamped) {
            bonusByPlayer.put(playerId, clamped);
            setDirty();
        }
        return clamped;
    }

    private static ShipQuotaData load(CompoundTag tag, HolderLookup.Provider registries) {
        ShipQuotaData data = new ShipQuotaData();
        CompoundTag entries = tag.getCompound(KEY_BONUS);
        for (String key : entries.getAllKeys()) {
            try {
                UUID playerId = UUID.fromString(key);
                int bonus = Mth.clamp(entries.getInt(key), 0, TweaksConfig.MAX_SHIP_LIMIT);
                if (bonus > 0) {
                    data.bonusByPlayer.put(playerId, bonus);
                }
            } catch (IllegalArgumentException ignored) {
                // 跳过格式异常的旧键值，避免损坏其余玩家的额度数据。
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag entries = new CompoundTag();
        for (Map.Entry<UUID, Integer> entry : bonusByPlayer.entrySet()) {
            int bonus = entry.getValue();
            if (bonus > 0) {
                entries.putInt(entry.getKey().toString(), bonus);
            }
        }
        tag.put(KEY_BONUS, entries);
        return tag;
    }
}
