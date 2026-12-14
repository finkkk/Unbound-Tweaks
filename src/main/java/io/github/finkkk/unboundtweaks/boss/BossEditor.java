package io.github.finkkk.unboundtweaks.boss;

import com.mojang.logging.LogUtils;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.BossRow;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Change;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Refresh;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Reply;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Save;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Snapshot;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Stat;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Status;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets.Values;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import me.moltea.unbound.api.creature.Bosses;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.Logger;

/**
 * Boss 倍率编辑器的服务端会话、权限校验与网络处理核心。
 * <p>
 * 每次打开界面颁发随机 {@link UUID} 会话令牌，结合 OP 实时复检、空闲 TTL 过期、请求速率限制和乐观锁版本号（revision）
 * 防护未授权写包、重放请求、刷包和并发覆盖。
 */
public final class BossEditor {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long MIN_REQUEST_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(150);
    private static final long SESSION_IDLE_TTL_NANOS = TimeUnit.MINUTES.toNanos(30);
    private static final Stat UNKNOWN_STAT = new Stat(Double.NaN, 0, 0);
    private static volatile Consumer<Snapshot> clientSnapshot = packet -> {};
    private static volatile Consumer<Reply> clientReply = packet -> {};

    private final Map<UUID, Session> sessions = new HashMap<>();

    public static void installClientHandlers(Consumer<Snapshot> snapshots, Consumer<Reply> replies) {
        clientSnapshot = Objects.requireNonNull(snapshots, "snapshots");
        clientReply = Objects.requireNonNull(replies, "replies");
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (packet, context) -> clientSnapshot.accept(packet));
        registrar.playToClient(Reply.TYPE, Reply.CODEC, (packet, context) -> clientReply.accept(packet));
        registrar.playToServer(Save.TYPE, Save.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                var tuning = BossTuning.of(player.serverLevel().getServer());
                if (!TweaksConfig.options().canEditBosses()) {
                    tuning.editor().close(player.getUUID());
                    reply(player, packet.token(), Status.FORBIDDEN);
                    return;
                }
                tuning.editor().save(tuning, player, packet);
            }
        });
        registrar.playToServer(Refresh.TYPE, Refresh.CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                var tuning = BossTuning.of(player.serverLevel().getServer());
                if (!TweaksConfig.options().canEditBosses()) {
                    tuning.editor().close(player.getUUID());
                    reply(player, packet.token(), Status.FORBIDDEN);
                    return;
                }
                tuning.editor().refresh(tuning, player, packet);
            }
        });
    }

    static int open(ServerPlayer player) {
        if (!TweaksConfig.options().canEditBosses() || !BossCommands.canManage(player.createCommandSourceStack())) {
            player.sendSystemMessage(message(Status.FORBIDDEN));
            return 0;
        }
        if (player.connection == null
                || !NetworkRegistry.hasChannel(player.connection, Snapshot.TYPE.id())
                || !NetworkRegistry.hasChannel(player.connection, Save.TYPE.id())
                || !NetworkRegistry.hasChannel(player.connection, Refresh.TYPE.id())
                || !NetworkRegistry.hasChannel(player.connection, Reply.TYPE.id())) {
            player.sendSystemMessage(Component.translatable("unboundtweaks.boss_editor.channel"));
            return 0;
        }
        List<ResourceLocation> ids = catalog();
        if (!fitsPacket(ids)) {
            player.sendSystemMessage(message(Status.CATALOG_LIMIT));
            return 0;
        }
        var tuning = BossTuning.of(player.serverLevel().getServer());
        UUID token = UUID.randomUUID();
        long now = System.nanoTime();
        tuning.editor().pruneExpired(now);
        tuning.editor().sessions.put(player.getUUID(), new Session(token, now));
        sendSnapshot(tuning, player, token, Status.OPEN, ids);
        return 1;
    }

    void close(UUID playerId) {
        sessions.remove(playerId);
    }

    private void save(BossTuning tuning, ServerPlayer player, Save packet) {
        if (!accept(player, packet.token())) {
            return;
        }
        List<ResourceLocation> ids = catalog();
        if (!fitsPacket(ids)) {
            reply(player, packet.token(), Status.CATALOG_LIMIT);
            return;
        }
        try {
            BossSettings replacement = replacement(tuning.settings(), tuning.revision(), packet, Set.copyOf(ids));
            if (replacement == null) {
                reply(player, packet.token(), Status.STALE);
                return;
            }
            tuning.save(player.serverLevel().getServer(), replacement);
            sendSnapshot(tuning, player, packet.token(), Status.SAVED, ids);
        } catch (IllegalArgumentException exception) {
            reply(player, packet.token(), Status.INVALID);
        } catch (IOException exception) {
            LOGGER.warn("Could not save boss editor changes", exception);
            reply(player, packet.token(), Status.FILE_ERROR);
        }
    }

    /**
     * 基于乐观锁版本号校验并一次性合并全局与单项修改，返回新配置；版本号不匹配时返回 {@code null}。
     */
    static BossSettings replacement(BossSettings current, long revision, Save packet, Set<ResourceLocation> allowed) {
        if (revision != packet.revision()) {
            return null;
        }
        if (packet.changes().size() > BossEditorPackets.MAX_BOSSES) {
            throw new IllegalArgumentException("Too many boss changes.");
        }
        Map<ResourceLocation, BossSettings.Multipliers> overrides = new HashMap<>(current.overrides());
        Set<ResourceLocation> seen = new HashSet<>();
        for (Change change : packet.changes()) {
            if (!allowed.contains(change.id()) || !seen.add(change.id())) {
                throw new IllegalArgumentException("Unknown or duplicated boss ID.");
            }
            BossSettings.Multipliers multipliers = change.values().checked();
            if (multipliers.equals(BossSettings.Multipliers.IDENTITY)) {
                overrides.remove(change.id());
            } else {
                overrides.put(change.id(), multipliers);
            }
        }
        return new BossSettings(packet.global().checked(), overrides);
    }

    private void refresh(BossTuning tuning, ServerPlayer player, Refresh packet) {
        if (!accept(player, packet.token())) {
            return;
        }
        List<ResourceLocation> ids = catalog();
        if (fitsPacket(ids)) {
            sendSnapshot(tuning, player, packet.token(), Status.REFRESHED, ids);
        } else {
            reply(player, packet.token(), Status.CATALOG_LIMIT);
        }
    }

    private boolean accept(ServerPlayer player, UUID token) {
        if (player.isRemoved() || player.hasDisconnected()) {
            close(player.getUUID());
            return false;
        }
        if (!BossCommands.canManage(player.createCommandSourceStack())) {
            close(player.getUUID());
            reply(player, token, Status.FORBIDDEN);
            return false;
        }
        long now = System.nanoTime();
        Session session = sessions.get(player.getUUID());
        if (session == null || !session.token.equals(token) || session.isExpired(now)) {
            if (session != null && session.isExpired(now)) {
                close(player.getUUID());
            }
            reply(player, token, Status.EXPIRED);
            return false;
        }
        if (session.requested && now - session.lastRequest < MIN_REQUEST_INTERVAL_NANOS) {
            reply(player, token, Status.TOO_FAST);
            return false;
        }
        session.lastRequest = now;
        session.lastActive = now;
        session.requested = true;
        return true;
    }

    private void pruneExpired(long now) {
        sessions.values().removeIf(session -> session.isExpired(now));
    }

    private static List<ResourceLocation> catalog() {
        return BossCatalog.bossIds().limit(BossEditorPackets.MAX_BOSSES + 1L).toList();
    }

    private static boolean fitsPacket(List<ResourceLocation> ids) {
        return ids.size() <= BossEditorPackets.MAX_BOSSES
                && ids.stream().allMatch(id -> id.toString().length() <= BossEditorPackets.MAX_ID_LENGTH);
    }

    private static void sendSnapshot(BossTuning tuning, ServerPlayer player, UUID token, Status status,
                                     List<ResourceLocation> ids) {
        BossSettings settings = tuning.settings();
        Map<ResourceLocation, Values> loaded = loadedValues(player, Set.copyOf(ids));
        List<BossRow> rows = ids.stream().map(id -> {
            AttributeSupplier attributes = BossCatalog.defaultAttributes(id);
            return new BossRow(
                    id,
                    Values.of(settings.override(id)),
                    stat(attributes, Attributes.MAX_HEALTH),
                    stat(attributes, Attributes.ATTACK_DAMAGE),
                    loaded.get(id)
            );
        }).toList();
        PacketDistributor.sendToPlayer(player, new Snapshot(
                token, tuning.revision(), status, Values.of(settings.global()), rows));
    }

    private static Stat stat(AttributeSupplier attributes, Holder<Attribute> attribute) {
        if (attributes == null || !attributes.hasAttribute(attribute)) {
            return UNKNOWN_STAT;
        }
        double base = attributes.getValue(attribute);
        if (attribute.value() instanceof RangedAttribute ranged) {
            return new Stat(base, ranged.getMinValue(), ranged.getMaxValue());
        }
        return new Stat(base, -Double.MAX_VALUE, Double.MAX_VALUE);
    }

    private static Map<ResourceLocation, Values> loadedValues(ServerPlayer admin, Set<ResourceLocation> ids) {
        Map<ResourceLocation, Values> found = new HashMap<>();
        BossCatalog.forEachLoadedUnboundLiving(admin.serverLevel().getServer(), living -> {
            if (!living.isAlive()) {
                return;
            }
            ResourceLocation id = Bosses.id(living);
            if (id != null && ids.contains(id) && !found.containsKey(id)) {
                double damage = living.getAttribute(Attributes.ATTACK_DAMAGE) == null
                        ? Double.NaN
                        : living.getAttributeValue(Attributes.ATTACK_DAMAGE);
                found.put(id, new Values(living.getMaxHealth(), damage));
            }
        });
        return found;
    }

    private static void reply(ServerPlayer player, UUID token, Status status) {
        if (player.connection != null && !player.hasDisconnected()
                && NetworkRegistry.hasChannel(player.connection, Reply.TYPE.id())) {
            PacketDistributor.sendToPlayer(player, new Reply(token, status));
        }
    }

    public static Component message(Status status) {
        return Component.translatable("unboundtweaks.boss_editor.status." + status.name().toLowerCase(Locale.ROOT));
    }

    private static final class Session {
        private final UUID token;
        private boolean requested;
        private long lastRequest;
        private long lastActive;

        private Session(UUID token, long now) {
            this.token = token;
            this.lastActive = now;
        }

        private boolean isExpired(long now) {
            return now - lastActive > SESSION_IDLE_TTL_NANOS;
        }
    }
}
