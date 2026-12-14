package io.github.finkkk.unboundtweaks.space;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.StationLeaseData.ExpiredNotice;
import io.github.finkkk.unboundtweaks.space.StationLeaseData.LeaseEntry;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.space.emitter.OrbitalHeartBlockEntity;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 玩家太空站现实时间续期与到期无条件自动强删管理器。
 * <p>
 * <ul>
 *   <li>新建太空站时立即分配初始现实有效期，并向站主及在线团队成员发送清晰的创建期限与强删警告；</li>
 *   <li>按现实时间（{@link System#currentTimeMillis()}）计时，支持离线经过与跨重启保持；</li>
 *   <li>快到期时按分级阶梯（72h / 24h / 6h / 1h / 30m / 10m / 3m / 1m）推送醒目预警与提示音，且玩家上线时自动提醒；</li>
 *   <li>到期后通过 {@link StationDeleter.DeleteMode#UNCONDITIONAL} 自动短暂加载区块并无视任何阻碍彻底清除，同时记录离线强删通知；</li>
 *   <li>玩家可使用「空间站续期许可」右键或直接在太空站管理终端内点击续期按钮延长有效期。</li>
 * </ul>
 */
public final class StationLeaseManager {
    private static final Logger LOGGER = LoggerFactory.getLogger(StationLeaseManager.class);
    public static final long MILLIS_PER_MINUTE = 60_000L;
    public static final long MILLIS_PER_HOUR = 3_600_000L;
    public static final long MILLIS_PER_DAY = 86_400_000L;

    /** 每 100 tick 检查现实时间租期。 */
    private static final int CHECK_INTERVAL_TICKS = 100;
    /** 避免同时并发触发过多自动强删造成区块加载尖峰。 */
    private static final int MAX_CONCURRENT_AUTO_DELETES = 2;
    /** 若自动强删因临时异常（如区块超时）失败，退避 5 分钟后再重试。 */
    private static final long RETRY_BACKOFF_MILLIS = 5 * MILLIS_PER_MINUTE;
    /** 玩家上线时，剩余时间 <= 24 小时的空间站立即推送到期提醒。 */
    private static final long LOGIN_WARN_THRESHOLD_MILLIS = 24 * MILLIS_PER_HOUR;

    /**
     * 分级预警阈值（从高到低，对应 warnStage = 1..N）。
     * 每次剩余时间落入更低阈值时推送一次预警，续期后自动重置 warnStage。
     */
    static final long[] WARN_THRESHOLDS_MILLIS = {
            72 * MILLIS_PER_HOUR,
            24 * MILLIS_PER_HOUR,
            6 * MILLIS_PER_HOUR,
            1 * MILLIS_PER_HOUR,
            30 * MILLIS_PER_MINUTE,
            10 * MILLIS_PER_MINUTE,
            3 * MILLIS_PER_MINUTE,
            1 * MILLIS_PER_MINUTE
    };

    private static final DateTimeFormatter DEADLINE_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());

    private static final Map<MinecraftServer, Map<String, Long>> RETRY_AFTER = new IdentityHashMap<>();

    private StationLeaseManager() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(StationLeaseManager::onServerTick);
        NeoForge.EVENT_BUS.addListener(StationLeaseManager::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(StationLeaseManager::onServerStopped);
    }

    /**
     * 由 {@link io.github.finkkk.unboundtweaks.mixin.OwnStationsReserveMixin} 在玩家新创建空间站时调用。
     */
    public static void onStationCreated(MinecraftServer server, OwnStation station) {
        if (server == null || station == null) {
            return;
        }
        var options = TweaksConfig.options();
        if (!options.stationLeaseEnabled()) {
            if (options.limitOneStationPerPlayer()) {
                Component teamTip = Component.translatable("unboundtweaks.station_limit.team_encourage")
                        .withStyle(ChatFormatting.AQUA);
                for (ServerPlayer member : onlineMembers(server, station)) {
                    member.sendSystemMessage(teamTip);
                }
            }
            return;
        }

        long now = System.currentTimeMillis();
        long durationMillis = hoursToMillis(options.stationDefaultLeaseHours());
        long expiresAt = now + durationMillis;
        StationLeaseData.of(server).put(station.id(), expiresAt, computeWarnStage(durationMillis));

        Component remaining = formatRemainingComponent(durationMillis);
        String deadline = formatDeadline(expiresAt);
        Component extendStr = formatHoursComponent(options.stationLeaseExtendHours());
        Component noticeBanner = Component.translatable(
                "unboundtweaks.station_lease.created_notice",
                station.displayName(), remaining, deadline
        );
        Component chatHeader = Component.translatable(
                "unboundtweaks.station_lease.created_chat_header",
                station.displayName(), station.id()
        ).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
        Component chatDuration = Component.translatable(
                "unboundtweaks.station_lease.created_chat_duration",
                remaining, deadline
        ).withStyle(ChatFormatting.YELLOW);
        Component chatWarning = Component.translatable(
                "unboundtweaks.station_lease.created_chat_warning",
                extendStr
        ).withStyle(ChatFormatting.RED);
        Component chatTeamTip = Component.translatable(
                "unboundtweaks.station_limit.team_encourage"
        ).withStyle(ChatFormatting.AQUA);

        for (ServerPlayer member : onlineMembers(server, station)) {
            Notice.send(member, Notice.Kind.WARN, noticeBanner);
            member.sendSystemMessage(chatHeader);
            member.sendSystemMessage(chatDuration);
            member.sendSystemMessage(chatWarning);
            if (options.limitOneStationPerPlayer()) {
                member.sendSystemMessage(chatTeamTip);
            }
            member.level().playSound(null, member.getX(), member.getY(), member.getZ(),
                    SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.85F, 1.0F);
        }
        LOGGER.info("Assigned initial space station lease for {} ({}) -> expires at {} ({}h)",
                station.id(), station.displayName().getString(), deadline, options.stationDefaultLeaseHours());
    }

    /**
     * 查询某座空间站的剩余毫秒数；若续期机制未启用返回 {@code -1}，若已到期返回 {@code 0}。
     */
    public static long remainingMillis(MinecraftServer server, OwnStation station) {
        if (server == null || station == null || !TweaksConfig.options().stationLeaseEnabled()) {
            return -1L;
        }
        LeaseEntry entry = ensureLease(server, station, System.currentTimeMillis());
        return Math.max(0L, entry.expiresAtMillis() - System.currentTimeMillis());
    }

    /**
     * 查询某座空间站的到期 UTC 毫秒时间戳；若续期机制未启用返回 {@code 0}。
     */
    public static long expiresAtMillis(MinecraftServer server, OwnStation station) {
        if (server == null || station == null || !TweaksConfig.options().stationLeaseEnabled()) {
            return 0L;
        }
        return ensureLease(server, station, System.currentTimeMillis()).expiresAtMillis();
    }

    private static LeaseEntry ensureLease(MinecraftServer server, OwnStation station, long now) {
        StationLeaseData data = StationLeaseData.of(server);
        LeaseEntry existing = data.get(station.id());
        if (existing != null) {
            return existing;
        }
        return assignLease(data, station.id(), now, TweaksConfig.options().stationDefaultLeaseHours());
    }

    private static LeaseEntry assignLease(StationLeaseData data, String stationId, long now, int hours) {
        long durationMillis = hoursToMillis(hours);
        long expiresAt = now + durationMillis;
        int stage = computeWarnStage(durationMillis);
        data.put(stationId, expiresAt, stage);
        return new LeaseEntry(expiresAt, stage);
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % CHECK_INTERVAL_TICKS != 0) {
            return;
        }

        var options = TweaksConfig.options();
        if (!options.stationLeaseEnabled()) {
            RETRY_AFTER.remove(server);
            return;
        }
        OwnStations stations = OwnStations.of(server);
        StationLeaseData data = StationLeaseData.of(server);
        Collection<OwnStation> allStations = stations.all();

        // 清理已不存在的空间站残留租期记录（例如被玩家正常拆解或 OP 删除的站点）。
        data.removeMissing(id -> stations.get(id) != null);
        var pendingRetries = RETRY_AFTER.get(server);
        if (pendingRetries != null) {
            pendingRetries.keySet().removeIf(id -> stations.get(id) == null);
        }

        if (allStations.isEmpty()) {
            return;
        }

        long now = System.currentTimeMillis();
        Map<String, Long> retryMap = RETRY_AFTER.computeIfAbsent(server, key -> new HashMap<>());

        for (OwnStation station : allStations) {
            String id = station.id();
            LeaseEntry entry = data.get(id);
            if (entry == null) {
                entry = assignLease(data, id, now, options.stationDefaultLeaseHours());
                notifyLegacyLeaseAssigned(server, station, entry.expiresAtMillis(), now);
            }

            long remaining = entry.expiresAtMillis() - now;
            if (remaining <= 0L) {
                tryTriggerExpiredAutoDelete(server, station, now, retryMap);
                continue;
            }

            int currentStage = computeWarnStage(remaining);
            if (currentStage > entry.warnStage()) {
                data.updateWarnStage(id, currentStage);
                sendExpiryWarning(server, station, remaining, entry.expiresAtMillis());
            }
        }
    }

    private static void notifyLegacyLeaseAssigned(MinecraftServer server, OwnStation station,
                                                  long expiresAt, long now) {
        long remaining = Math.max(0L, expiresAt - now);
        Component remainingComp = formatRemainingComponent(remaining);
        String deadline = formatDeadline(expiresAt);
        Component msg = Component.translatable(
                "unboundtweaks.station_lease.legacy_assigned",
                station.displayName(), station.id(), remainingComp, deadline
        ).withStyle(ChatFormatting.YELLOW);
        for (ServerPlayer member : onlineMembers(server, station)) {
            member.sendSystemMessage(msg);
        }
        LOGGER.info("Backfilled lease for existing station {} -> expires at {}", station.id(), deadline);
    }

    private static void sendExpiryWarning(MinecraftServer server, OwnStation station,
                                          long remainingMillis, long expiresAtMillis) {
        List<ServerPlayer> members = onlineMembers(server, station);
        if (members.isEmpty()) {
            return;
        }
        boolean urgent = remainingMillis <= MILLIS_PER_HOUR;
        Component remainingComp = formatRemainingComponent(remainingMillis);
        String deadline = formatDeadline(expiresAtMillis);
        Component noticeMsg = Component.translatable(
                urgent ? "unboundtweaks.station_lease.warn_urgent_notice" : "unboundtweaks.station_lease.warn_notice",
                station.displayName(), remainingComp
        );
        Component chatLine1 = Component.translatable(
                urgent ? "unboundtweaks.station_lease.warn_urgent_chat" : "unboundtweaks.station_lease.warn_chat",
                station.displayName(), station.id(), remainingComp, deadline
        ).withStyle(urgent ? ChatFormatting.RED : ChatFormatting.GOLD, ChatFormatting.BOLD);
        Component chatLine2 = Component.translatable(
                "unboundtweaks.station_lease.warn_action_hint"
        ).withStyle(urgent ? ChatFormatting.RED : ChatFormatting.YELLOW);

        Notice.Kind kind = urgent ? Notice.Kind.DENY : Notice.Kind.WARN;
        for (ServerPlayer member : members) {
            Notice.send(member, kind, noticeMsg);
            member.sendSystemMessage(chatLine1);
            member.sendSystemMessage(chatLine2);
            member.level().playSound(null, member.getX(), member.getY(), member.getZ(),
                    urgent ? SoundEvents.NOTE_BLOCK_PLING.value() : SoundEvents.NOTE_BLOCK_BELL.value(),
                    SoundSource.PLAYERS, 0.9F, urgent ? 0.65F : 1.05F);
        }
    }

    private static void tryTriggerExpiredAutoDelete(MinecraftServer server, OwnStation station,
                                                    long now, Map<String, Long> retryMap) {
        String stationId = station.id();
        if (StationDeleter.isDeleting(server, stationId)) {
            return;
        }
        Long retryAfter = retryMap.get(stationId);
        if (retryAfter != null && now < retryAfter) {
            return;
        }
        if (StationDeleter.activeJobCount(server) >= MAX_CONCURRENT_AUTO_DELETES) {
            return;
        }

        // 预先快照站主与团队成员 UUID，因为彻底删除完成后 OwnStation 会从 OwnStations 中移出。
        Set<UUID> notifyMembers = allMemberIds(station);
        String stationNamePlain = station.displayName().getString();
        Component stationNameComp = station.displayName();

        LOGGER.warn("Space station {} ({}) lease expired! Initiating unconditional automatic remote deletion.",
                stationId, stationNamePlain);

        StationDeleter.requestDelete(
                server,
                stationId,
                null,
                "LeaseSystem",
                StationDeleter.DeleteMode.UNCONDITIONAL,
                true,
                new StationDeleter.DeleteListener() {
                    @Override
                    public void onStarted(String id, Component name) {
                        Component msg = Component.translatable(
                                "unboundtweaks.station_lease.expired_deleting", name, id)
                                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
                        for (UUID memberId : notifyMembers) {
                            ServerPlayer online = server.getPlayerList().getPlayer(memberId);
                            if (online != null && !online.hasDisconnected()) {
                                online.sendSystemMessage(msg);
                            }
                        }
                    }

                    @Override
                    public void onWarnings(String id, Component name, List<Component> warnings) {
                        // UNCONDITIONAL 模式不会触发警告阶段。
                    }

                    @Override
                    public void onBlocked(String id, Component name, List<Component> reasons) {
                        // UNCONDITIONAL 模式不会触发阻碍阶段。
                    }

                    @Override
                    public void onSucceeded(String id, Component name) {
                        retryMap.remove(id);
                        StationLeaseData data = StationLeaseData.of(server);
                        data.remove(id);
                        long deletedAt = System.currentTimeMillis();
                        Component doneChat = Component.translatable(
                                "unboundtweaks.station_lease.expired_deleted_chat", name, id)
                                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
                        for (UUID memberId : notifyMembers) {
                            ServerPlayer online = server.getPlayerList().getPlayer(memberId);
                            if (online != null && !online.hasDisconnected()) {
                                online.sendSystemMessage(doneChat);
                            } else {
                                data.addOfflineNotice(memberId, id, stationNamePlain, deletedAt);
                            }
                        }
                        LOGGER.warn("Expired space station {} ({}) was unconditionally deleted and cleaned up.",
                                id, stationNamePlain);
                    }

                    @Override
                    public void onFailed(String id, Component reason) {
                        retryMap.put(id, System.currentTimeMillis() + RETRY_BACKOFF_MILLIS);
                        LOGGER.error("Expired space station {} automatic deletion failed (will retry in 5 min): {}",
                                id, reason.getString());
                    }
                }
        );
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        StationLeaseData data = StationLeaseData.of(server);

        // 1. 优先推送离线期间被到期强删的空间站通知（即使后续关闭了续期开关，已删记录也应告知玩家）。
        List<ExpiredNotice> offline = data.drainOfflineNotices(player.getUUID());
        if (!offline.isEmpty()) {
            player.sendSystemMessage(Component.translatable(
                    "unboundtweaks.station_lease.login_deleted_header", offline.size())
                    .withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
            for (ExpiredNotice item : offline) {
                player.sendSystemMessage(Component.translatable(
                        "unboundtweaks.station_lease.login_deleted_entry",
                        item.stationName(), item.stationId(), formatDeadline(item.deletedAtMillis()))
                        .withStyle(ChatFormatting.RED));
            }
            Notice.send(player, Notice.Kind.DENY, Component.translatable(
                    "unboundtweaks.station_lease.login_deleted_notice", offline.size()));
        }

        // 2. 若续期机制开启，检查玩家所属/团队的空间站是否有 <= 24 小时即将到期的站点并立刻预警。
        if (!TweaksConfig.options().stationLeaseEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        List<OwnStation> urgentStations = new ArrayList<>();
        Map<String, LeaseEntry> entries = new HashMap<>();
        for (OwnStation station : OwnStations.of(server).all()) {
            if (!station.member(player.getUUID())) {
                continue;
            }
            LeaseEntry entry = ensureLease(server, station, now);
            if (entry.expiresAtMillis() - now <= LOGIN_WARN_THRESHOLD_MILLIS) {
                urgentStations.add(station);
                entries.put(station.id(), entry);
            }
        }
        if (!urgentStations.isEmpty()) {
            urgentStations.sort(Comparator.comparingLong(s -> entries.get(s.id()).expiresAtMillis()));
            player.sendSystemMessage(Component.translatable(
                    "unboundtweaks.station_lease.login_expiring_header", urgentStations.size())
                    .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
            for (OwnStation station : urgentStations) {
                LeaseEntry entry = entries.get(station.id());
                long remaining = Math.max(0L, entry.expiresAtMillis() - now);
                boolean critical = remaining <= MILLIS_PER_HOUR;
                player.sendSystemMessage(Component.translatable(
                        "unboundtweaks.station_lease.login_expiring_entry",
                        station.displayName(),
                        station.id(),
                        formatRemainingComponent(remaining),
                        formatDeadline(entry.expiresAtMillis()))
                        .withStyle(critical ? ChatFormatting.RED : ChatFormatting.YELLOW));
            }
            player.sendSystemMessage(Component.translatable("unboundtweaks.station_lease.warn_action_hint")
                    .withStyle(ChatFormatting.YELLOW));
            OwnStation first = urgentStations.get(0);
            long firstRem = Math.max(0L, entries.get(first.id()).expiresAtMillis() - now);
            Notice.send(player, firstRem <= MILLIS_PER_HOUR ? Notice.Kind.DENY : Notice.Kind.WARN,
                    Component.translatable("unboundtweaks.station_lease.warn_notice",
                            first.displayName(), formatRemainingComponent(firstRem)));
        }
    }

    /**
     * 玩家手持「空间站续期许可」右键空气或地面轨道发射台时调用。
     * <p>
     * 目标空间站解析优先级：
     * <ol>
     *   <li>若右键了绑定着自己/团队空间站的地面轨道发射台核心，直接续期该空间站；</li>
     *   <li>若玩家正身处某座自己/团队的空间站内部，直接续期当前所在空间站；</li>
     *   <li>若玩家名下/团队只有 1 座空间站，直接续期该空间站；</li>
     *   <li>若玩家名下/团队有多座空间站，自动挑选剩余期限最短（最紧急）的一座续期。</li>
     * </ol>
     */
    public static boolean useLeasePermit(ServerPlayer player, ItemStack stack, BlockPos clickedEmitterPos) {
        if (player == null || !player.isAlive() || player.hasDisconnected()) {
            return false;
        }
        var options = TweaksConfig.options();
        if (!options.stationLeaseEnabled()) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.disabled")
                    .withStyle(ChatFormatting.YELLOW);
            Notice.send(player, Notice.Kind.HINT, msg);
            player.displayClientMessage(msg, false);
            return false;
        }

        MinecraftServer server = player.serverLevel().getServer();
        OwnStation target = resolveTargetStationForPermit(server, player, clickedEmitterPos);
        if (target == null) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.no_station")
                    .withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, msg);
            player.displayClientMessage(msg, false);
            return false;
        }
        return extendStationWithItem(server, player, target, stack);
    }

    /**
     * 玩家在太空站管理终端中点击「续期」按钮时调用：从玩家背包扣除 1 张「空间站续期许可」为指定空间站续期。
     */
    public static boolean renewStationFromTerminal(ServerPlayer player, String stationId) {
        if (player == null || !player.isAlive() || player.hasDisconnected()) {
            return false;
        }
        var options = TweaksConfig.options();
        if (!options.stationLeaseEnabled()) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.disabled")
                    .withStyle(ChatFormatting.YELLOW);
            Notice.send(player, Notice.Kind.HINT, msg);
            player.displayClientMessage(msg, false);
            return false;
        }
        MinecraftServer server = player.serverLevel().getServer();
        OwnStation target = OwnStations.of(server).get(stationId);
        if (target == null) {
            Component msg = Component.translatable("unboundtweaks.station_delete.not_found", stationId)
                    .withStyle(ChatFormatting.RED);
            player.displayClientMessage(msg, false);
            return false;
        }
        if (!target.member(player.getUUID()) && !ServerAccess.isOperator(player)) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.not_member")
                    .withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, msg);
            player.displayClientMessage(msg, false);
            return false;
        }
        ItemStack permitStack = findPermitInInventory(player);
        if (permitStack.isEmpty()) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.missing_item")
                    .withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, msg);
            player.displayClientMessage(msg, false);
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.7F, 1.0F);
            return false;
        }
        return extendStationWithItem(server, player, target, permitStack);
    }

    private static boolean extendStationWithItem(MinecraftServer server, ServerPlayer player,
                                                 OwnStation target, ItemStack stack) {
        if (StationDeleter.isDeleting(server, target.id())) {
            Component msg = Component.translatable("unboundtweaks.station_lease.permit.deleting", target.displayName())
                    .withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, msg);
            player.displayClientMessage(msg, false);
            return false;
        }

        var options = TweaksConfig.options();
        long now = System.currentTimeMillis();
        LeaseEntry current = ensureLease(server, target, now);
        long baseTime = Math.max(now, current.expiresAtMillis());
        long currentRemaining = Math.max(0L, current.expiresAtMillis() - now);
        long maxMillis = options.stationMaxLeaseHours() > 0
                ? hoursToMillis(options.stationMaxLeaseHours())
                : Long.MAX_VALUE;

        if (maxMillis != Long.MAX_VALUE && currentRemaining >= maxMillis) {
            Component msg = Component.translatable(
                    "unboundtweaks.station_lease.permit.at_max",
                    target.displayName(),
                    formatRemainingComponent(currentRemaining),
                    formatHoursComponent(options.stationMaxLeaseHours())
            ).withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, msg);
            player.displayClientMessage(msg, false);
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.7F, 1.0F);
            return false;
        }

        long extendMillis = hoursToMillis(options.stationLeaseExtendHours());
        long uncappedExpires = safeAdd(baseTime, extendMillis);
        long newExpires = maxMillis == Long.MAX_VALUE
                ? uncappedExpires
                : Math.min(uncappedExpires, safeAdd(now, maxMillis));
        long actualAdded = Math.max(0L, newExpires - baseTime);
        if (actualAdded <= 0L) {
            return false;
        }

        long newRemaining = Math.max(0L, newExpires - now);
        StationLeaseData.of(server).put(target.id(), newExpires, computeWarnStage(newRemaining));
        Map<String, Long> retryMap = RETRY_AFTER.get(server);
        if (retryMap != null) {
            retryMap.remove(target.id());
        }
        stack.consume(1, player);

        Component addedComp = formatRemainingComponent(actualAdded);
        Component newRemComp = formatRemainingComponent(newRemaining);
        String deadline = formatDeadline(newExpires);
        Component successMsg = Component.translatable(
                "unboundtweaks.station_lease.permit.extended",
                target.displayName(), addedComp, newRemComp, deadline
        ).withStyle(ChatFormatting.GREEN);
        Notice.send(player, Notice.Kind.DONE, successMsg);
        player.displayClientMessage(successMsg, false);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.65F, 1.35F);

        // 同步通知在线团队其他成员续期成功。
        Component teamMsg = Component.translatable(
                "unboundtweaks.station_lease.permit.extended_team",
                player.getDisplayName(), target.displayName(), addedComp, newRemComp, deadline
        ).withStyle(ChatFormatting.AQUA);
        for (ServerPlayer member : onlineMembers(server, target)) {
            if (!member.getUUID().equals(player.getUUID())) {
                member.sendSystemMessage(teamMsg);
            }
        }
        return true;
    }

    private static OwnStation resolveTargetStationForPermit(MinecraftServer server, ServerPlayer player,
                                                            BlockPos clickedEmitterPos) {
        OwnStations stations = OwnStations.of(server);
        UUID playerId = player.getUUID();

        // 1. 优先检查是否右键了绑定空间站的地面发射台核心。
        if (clickedEmitterPos != null) {
            ServerLevel level = player.serverLevel();
            if (level.getBlockEntity(clickedEmitterPos) instanceof OrbitalHeartBlockEntity heart) {
                String linkedId = heart.station();
                if (linkedId != null && !linkedId.isEmpty()) {
                    OwnStation linked = stations.get(linkedId);
                    if (linked != null && (linked.member(playerId) || ServerAccess.isOperator(player))) {
                        return linked;
                    }
                }
            }
        }

        // 2. 检查玩家当前是否身处某座自己/团队空间站内。
        OwnStation atHere = OwnStations.at(player.serverLevel().dimension(), player.position(), 24.0);
        if (atHere != null) {
            OwnStation live = stations.get(atHere.id());
            if (live != null && live.member(playerId)) {
                return live;
            }
        }

        // 3. 否则从玩家所属/团队空间站中挑选剩余期限最短（最紧急）的一座。
        long now = System.currentTimeMillis();
        OwnStation mostUrgent = null;
        long shortestExpires = Long.MAX_VALUE;
        for (OwnStation station : stations.all()) {
            if (!station.member(playerId)) {
                continue;
            }
            long expires = ensureLease(server, station, now).expiresAtMillis();
            if (mostUrgent == null || expires < shortestExpires) {
                mostUrgent = station;
                shortestExpires = expires;
            }
        }
        return mostUrgent;
    }

    private static ItemStack findPermitInInventory(ServerPlayer player) {
        if (player.getMainHandItem().is(TweaksItems.STATION_LEASE_PERMIT.get())) {
            return player.getMainHandItem();
        }
        if (player.getOffhandItem().is(TweaksItems.STATION_LEASE_PERMIT.get())) {
            return player.getOffhandItem();
        }
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack candidate = inv.getItem(i);
            if (candidate.is(TweaksItems.STATION_LEASE_PERMIT.get())) {
                return candidate;
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * 挂载于 {@code /unboundtweaks station lease ...} 下的管理员指令子树。
     */
    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("lease")
                .requires(ServerAccess::canConfigure)
                .then(Commands.literal("config").executes(StationLeaseManager::describeConfig))
                .then(Commands.literal("enabled")
                        .executes(StationLeaseManager::describeConfig)
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(StationLeaseManager::updateEnabled)))
                .then(Commands.literal("default")
                        .executes(StationLeaseManager::describeConfig)
                        .then(Commands.argument("hours", IntegerArgumentType.integer(1, TweaksConfig.MAX_STATION_LEASE_HOURS))
                                .executes(StationLeaseManager::updateDefaultHours)))
                .then(Commands.literal("extend")
                        .executes(StationLeaseManager::describeConfig)
                        .then(Commands.argument("hours", IntegerArgumentType.integer(1, TweaksConfig.MAX_STATION_LEASE_HOURS))
                                .executes(StationLeaseManager::updateExtendHours)))
                .then(Commands.literal("max")
                        .executes(StationLeaseManager::describeConfig)
                        .then(Commands.argument("hours", IntegerArgumentType.integer(0, TweaksConfig.MAX_STATION_LEASE_HOURS))
                                .executes(StationLeaseManager::updateMaxHours)))
                .then(Commands.literal("info")
                        .then(Commands.argument("stationId", StringArgumentType.string())
                                .suggests(StationLeaseManager::suggestStationIds)
                                .executes(StationLeaseManager::describeStationLease)))
                .then(Commands.literal("add")
                        .then(Commands.argument("stationId", StringArgumentType.string())
                                .suggests(StationLeaseManager::suggestStationIds)
                                .then(Commands.argument("hours", IntegerArgumentType.integer(-87600, 87600))
                                        .executes(StationLeaseManager::addStationHours))))
                .then(Commands.literal("set")
                        .then(Commands.argument("stationId", StringArgumentType.string())
                                .suggests(StationLeaseManager::suggestStationIds)
                                .then(Commands.argument("hours", IntegerArgumentType.integer(0, 87600))
                                        .executes(StationLeaseManager::setStationHours))));
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestStationIds(
            CommandContext<CommandSourceStack> context,
            com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        List<String> ids = new ArrayList<>();
        for (OwnStation station : OwnStations.of(context.getSource().getServer()).all()) {
            ids.add(station.id());
        }
        ids.sort(String::compareTo);
        return SharedSuggestionProvider.suggest(ids, builder);
    }

    private static int describeConfig(CommandContext<CommandSourceStack> context) {
        var opt = TweaksConfig.options();
        Component state = Component.translatable(opt.stationLeaseEnabled()
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        Component maxComp = opt.stationMaxLeaseHours() <= 0
                ? Component.translatable("unboundtweaks.station_lease.unlimited")
                : formatHoursComponent(opt.stationMaxLeaseHours());
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.config",
                state,
                formatHoursComponent(opt.stationDefaultLeaseHours()),
                formatHoursComponent(opt.stationLeaseExtendHours()),
                maxComp
        ), false);
        return 1;
    }

    private static int updateEnabled(CommandContext<CommandSourceStack> context) {
        boolean enabled = BoolArgumentType.getBool(context, "enabled");
        TweaksConfig.setStationLeaseEnabled(enabled);
        Component state = Component.translatable(enabled
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.enabled_updated", state), true);
        return 1;
    }

    private static int updateDefaultHours(CommandContext<CommandSourceStack> context) {
        int hours = IntegerArgumentType.getInteger(context, "hours");
        TweaksConfig.setStationDefaultLeaseHours(hours);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.default_updated", formatHoursComponent(hours)), true);
        return 1;
    }

    private static int updateExtendHours(CommandContext<CommandSourceStack> context) {
        int hours = IntegerArgumentType.getInteger(context, "hours");
        TweaksConfig.setStationLeaseExtendHours(hours);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.extend_updated", formatHoursComponent(hours)), true);
        return 1;
    }

    private static int updateMaxHours(CommandContext<CommandSourceStack> context) {
        int hours = IntegerArgumentType.getInteger(context, "hours");
        TweaksConfig.setStationMaxLeaseHours(hours);
        Component maxComp = hours <= 0
                ? Component.translatable("unboundtweaks.station_lease.unlimited")
                : formatHoursComponent(hours);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.max_updated", maxComp), true);
        return 1;
    }

    private static int describeStationLease(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String stationId = StringArgumentType.getString(context, "stationId").trim();
        OwnStation station = OwnStations.of(server).get(stationId);
        if (station == null) {
            source.sendFailure(Component.translatable("unboundtweaks.station_delete.not_found", stationId));
            return 0;
        }
        long now = System.currentTimeMillis();
        LeaseEntry entry = StationLeaseData.of(server).get(stationId);
        if (entry == null) {
            if (!TweaksConfig.options().stationLeaseEnabled()) {
                return describeConfig(context);
            }
            entry = ensureLease(server, station, now);
        }
        long expiresAt = entry.expiresAtMillis();
        long remaining = Math.max(0L, expiresAt - now);
        source.sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.info",
                station.displayName(),
                stationId,
                formatRemainingComponent(remaining),
                formatDeadline(expiresAt)
        ), false);
        return 1;
    }

    private static int addStationHours(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String stationId = StringArgumentType.getString(context, "stationId").trim();
        int deltaHours = IntegerArgumentType.getInteger(context, "hours");
        OwnStation station = OwnStations.of(server).get(stationId);
        if (station == null) {
            source.sendFailure(Component.translatable("unboundtweaks.station_delete.not_found", stationId));
            return 0;
        }
        long now = System.currentTimeMillis();
        LeaseEntry current = ensureLease(server, station, now);
        long base = deltaHours >= 0 ? Math.max(now, current.expiresAtMillis()) : current.expiresAtMillis();
        long nextExpires = safeAdd(base, hoursToMillis(deltaHours));
        long nextRemaining = Math.max(0L, nextExpires - now);
        StationLeaseData.of(server).put(stationId, nextExpires, computeWarnStage(nextRemaining));
        Map<String, Long> retryMap = RETRY_AFTER.get(server);
        if (retryMap != null) {
            retryMap.remove(stationId);
        }
        source.sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.updated",
                station.displayName(),
                stationId,
                formatRemainingComponent(nextRemaining),
                formatDeadline(nextExpires)
        ), true);
        return 1;
    }

    private static int setStationHours(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String stationId = StringArgumentType.getString(context, "stationId").trim();
        int hours = IntegerArgumentType.getInteger(context, "hours");
        OwnStation station = OwnStations.of(server).get(stationId);
        if (station == null) {
            source.sendFailure(Component.translatable("unboundtweaks.station_delete.not_found", stationId));
            return 0;
        }
        long now = System.currentTimeMillis();
        long nextRemaining = hoursToMillis(hours);
        long nextExpires = safeAdd(now, nextRemaining);
        StationLeaseData.of(server).put(stationId, nextExpires, computeWarnStage(nextRemaining));
        Map<String, Long> retryMap = RETRY_AFTER.get(server);
        if (retryMap != null) {
            retryMap.remove(stationId);
        }
        source.sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_lease.command.updated",
                station.displayName(),
                stationId,
                formatRemainingComponent(nextRemaining),
                formatDeadline(nextExpires)
        ), true);
        return 1;
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        RETRY_AFTER.remove(server);
    }

    /** 根据剩余毫秒数计算当前所处的预警阶梯编号（0 = 安全充裕，1..N = 已进入对应预警区间）。 */
    static int computeWarnStage(long remainingMillis) {
        int stage = 0;
        for (int i = 0; i < WARN_THRESHOLDS_MILLIS.length; i++) {
            if (remainingMillis <= WARN_THRESHOLDS_MILLIS[i]) {
                stage = i + 1;
            }
        }
        return stage;
    }

    public static long hoursToMillis(int hours) {
        return (long) hours * MILLIS_PER_HOUR;
    }

    public static String formatDeadline(long epochMillis) {
        return DEADLINE_FORMAT.format(Instant.ofEpochMilli(epochMillis));
    }

    /** 将配置小时数格式化为易读文本（整天数优先显示天，否则显示小时）。 */
    public static Component formatHoursComponent(int hours) {
        if (hours >= 24 && hours % 24 == 0) {
            return Component.translatable("unboundtweaks.station_lease.duration_days", hours / 24);
        }
        if (hours >= 24) {
            return Component.translatable("unboundtweaks.station_lease.duration_days_hours", hours / 24, hours % 24);
        }
        return Component.translatable("unboundtweaks.station_lease.duration_hours", hours);
    }

    /** 将剩余毫秒数格式化为易读倒计时文本（客户端与服务端通用）。 */
    public static Component formatRemainingComponent(long remainingMillis) {
        if (remainingMillis <= 0L) {
            return Component.translatable("unboundtweaks.station_lease.expired_label");
        }
        long totalMinutes = (remainingMillis + MILLIS_PER_MINUTE - 1L) / MILLIS_PER_MINUTE;
        if (totalMinutes <= 1L && remainingMillis < MILLIS_PER_MINUTE) {
            return Component.translatable("unboundtweaks.station_lease.duration_under_min");
        }
        long days = totalMinutes / (24L * 60L);
        long hours = (totalMinutes % (24L * 60L)) / 60L;
        long minutes = totalMinutes % 60L;
        if (days > 0L) {
            return hours > 0L
                    ? Component.translatable("unboundtweaks.station_lease.duration_days_hours", days, hours)
                    : Component.translatable("unboundtweaks.station_lease.duration_days", days);
        }
        if (hours > 0L) {
            return minutes > 0L
                    ? Component.translatable("unboundtweaks.station_lease.duration_hours_mins", hours, minutes)
                    : Component.translatable("unboundtweaks.station_lease.duration_hours", hours);
        }
        return Component.translatable("unboundtweaks.station_lease.duration_mins", minutes);
    }

    private static long safeAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException overflow) {
            return b >= 0L ? Long.MAX_VALUE : 0L;
        }
    }

    private static Set<UUID> allMemberIds(OwnStation station) {
        Set<UUID> ids = new LinkedHashSet<>();
        if (station.owner() != null) {
            ids.add(station.owner());
        }
        if (station.team() != null) {
            for (OwnStation.Mate mate : station.team()) {
                if (mate != null && mate.id() != null) {
                    ids.add(mate.id());
                }
            }
        }
        return ids;
    }

    private static List<ServerPlayer> onlineMembers(MinecraftServer server, OwnStation station) {
        List<ServerPlayer> out = new ArrayList<>();
        for (UUID id : allMemberIds(station)) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && !player.hasDisconnected()) {
                out.add(player);
            }
        }
        return out;
    }
}
