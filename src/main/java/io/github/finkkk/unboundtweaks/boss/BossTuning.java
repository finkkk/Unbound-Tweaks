package io.github.finkkk.unboundtweaks.boss;

import com.mojang.logging.LogUtils;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.io.IOException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import me.moltea.unbound.api.creature.Bosses;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * 按 {@link MinecraftServer} 隔离的 Boss 属性倍率管理器。
 * <p>
 * 关键实现约定：
 * <ul>
 *   <li>召唤与实体入世界事件都先排入 {@link #pending}，延后到 {@link ServerTickEvent.Post} 统一应用，
 *       避开 {@link EntityJoinLevelEvent} 可被取消及 Unbound 召唤期属性初始化尚未完成的窗口。</li>
 *   <li>属性修饰器使用持久化永久修饰器（{@code addOrReplacePermanentModifier}），确保存档重载时
 *       Minecraft 先恢复修改后的最大生命，再读入当前生命值，避免 Boss 血量被截断。</li>
 *   <li>当 {@code bossMultipliers} 开关关闭时，已入世界的历史 Boss 仍会走清理流程移除本模组修饰器并保持当前血量比例。</li>
 * </ul>
 */
public final class BossTuning {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation HEALTH_MODIFIER = UnboundTweaks.id("boss_health");
    private static final ResourceLocation DAMAGE_MODIFIER = UnboundTweaks.id("boss_damage");
    /** 按比例缩放受损 Boss 生命值时的安全正下限，避免 Float.MIN_VALUE 在同步或判定中近似为 0。 */
    private static final float MIN_SCALED_HEALTH = 0.01F;
    private static final Map<MinecraftServer, BossTuning> SESSIONS = new IdentityHashMap<>();

    private final BossSettingsFile file;
    private final BossEditor editor = new BossEditor();
    private Map<UUID, LivingEntity> pending = new HashMap<>();
    private BossSettings settings = BossSettings.DEFAULT;
    private long revision;
    private boolean readFailed;

    private BossTuning(MinecraftServer server) {
        file = new BossSettingsFile(server.getWorldPath(LevelResource.ROOT).resolve("unboundtweaks-bosses.json"));
        if (!TweaksConfig.options().bossMultipliers()) {
            return;
        }
        try {
            settings = file.read();
        } catch (IOException exception) {
            readFailed = true;
            LOGGER.warn("Could not load Unbound Tweaks boss settings. Repair the file and run /unboundtweaks boss reload.",
                    exception);
        }
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, BossTuning::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(BossTuning::onServerTick);
        NeoForge.EVENT_BUS.addListener(BossTuning::onServerStopped);
        NeoForge.EVENT_BUS.addListener(BossTuning::onPlayerLoggedOut);
    }

    public static void bossSummoned(LivingEntity boss) {
        if (boss == null || !boss.isAlive() || !TweaksConfig.options().bossMultipliers()) {
            return;
        }
        if (boss.level() instanceof ServerLevel level) {
            queue(level.getServer(), boss);
        }
    }

    static BossTuning of(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        synchronized (SESSIONS) {
            return SESSIONS.computeIfAbsent(server, BossTuning::new);
        }
    }

    private static BossTuning getIfPresent(MinecraftServer server) {
        synchronized (SESSIONS) {
            return SESSIONS.get(server);
        }
    }

    BossSettings settings() {
        return settings;
    }

    long revision() {
        return revision;
    }

    BossEditor editor() {
        return editor;
    }

    void save(MinecraftServer server, BossSettings replacement) throws IOException {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(replacement, "replacement");
        if (!TweaksConfig.options().bossMultipliers()) {
            throw new IOException("Boss multipliers are disabled in server configuration.");
        }
        if (readFailed) {
            throw new IOException("Repair unboundtweaks-bosses.json and reload it before saving changes.");
        }
        file.write(replacement);
        apply(server, replacement);
    }

    void reload(MinecraftServer server) throws IOException {
        Objects.requireNonNull(server, "server");
        BossSettings replacement;
        try {
            replacement = file.read();
        } catch (IOException exception) {
            readFailed = true;
            throw exception;
        }
        readFailed = false;
        apply(server, replacement);
    }

    private void apply(MinecraftServer server, BossSettings replacement) {
        if (!settings.equals(replacement)) {
            revision++;
        }
        settings = replacement;
        BossCatalog.forEachLoadedUnboundLiving(server, this::tune);
    }

    private static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level
                && event.getEntity() instanceof LivingEntity living
                && BossCatalog.isUnboundEntity(living)
                && Bosses.isBoss(living)) {
            queue(level.getServer(), living);
        }
    }

    private static void queue(MinecraftServer server, LivingEntity boss) {
        if (server.isStopped()) {
            return;
        }
        if (server.isSameThread()) {
            of(server).pending.put(boss.getUUID(), boss);
        } else {
            server.execute(() -> {
                if (!server.isStopped()) {
                    of(server).pending.put(boss.getUUID(), boss);
                }
            });
        }
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        BossTuning tuning = getIfPresent(event.getServer());
        if (tuning == null || tuning.pending.isEmpty()) {
            return;
        }
        // 交换队列后再遍历，避免调参过程中触发的新入队事件产生并发修改异常。
        Map<UUID, LivingEntity> batch = tuning.pending;
        tuning.pending = new HashMap<>();
        for (LivingEntity boss : batch.values()) {
            if (boss.level() instanceof ServerLevel level && level.getEntity(boss.getUUID()) == boss) {
                tuning.tune(boss);
            }
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        synchronized (SESSIONS) {
            SESSIONS.remove(event.getServer());
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity().level() instanceof ServerLevel level) {
            BossTuning tuning = getIfPresent(level.getServer());
            if (tuning != null) {
                tuning.editor.close(event.getEntity().getUUID());
            }
        }
    }

    private void tune(LivingEntity boss) {
        if (!boss.isAlive()) {
            return;
        }
        ResourceLocation id = Bosses.id(boss);
        if (!BossCatalog.isUnboundId(id)) {
            return;
        }
        // 关闭开关后仍使用 IDENTITY 执行一次修饰器移除，清理旧存档里残留的永久修饰器。
        BossSettings.Multipliers values = TweaksConfig.options().bossMultipliers()
                ? settings.effective(id)
                : BossSettings.Multipliers.IDENTITY;
        float previousMax = boss.getMaxHealth();
        float previousHealth = boss.getHealth();
        updateModifier(boss.getAttribute(Attributes.MAX_HEALTH), HEALTH_MODIFIER, values.health());
        updateModifier(boss.getAttribute(Attributes.ATTACK_DAMAGE), DAMAGE_MODIFIER, values.damage());
        float newMax = boss.getMaxHealth();
        if (previousMax != newMax && previousMax > 0.0F && newMax > 0.0F) {
            boss.setHealth(scaleHealth(previousHealth, previousMax, newMax));
        }
    }

    static float scaleHealth(float previousHealth, float previousMax, float newMax) {
        if (previousHealth >= previousMax) {
            return newMax;
        }
        float scaled = (float) ((double) previousHealth / previousMax * newMax);
        float minAlive = Math.min(newMax, MIN_SCALED_HEALTH);
        return Math.max(minAlive, Math.min(newMax, scaled));
    }

    private static void updateModifier(AttributeInstance attribute, ResourceLocation id, double multiplier) {
        if (attribute == null) {
            return;
        }
        if (multiplier == 1.0) {
            attribute.removeModifier(id);
            return;
        }
        double amount = multiplier - 1.0;
        AttributeModifier existing = attribute.getModifier(id);
        if (existing == null || existing.amount() != amount
                || existing.operation() != AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
            // 持久化写入实体 NBT，保证存档重读时最大血量修饰器先于当前血量恢复。
            attribute.addOrReplacePermanentModifier(new AttributeModifier(
                    id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
