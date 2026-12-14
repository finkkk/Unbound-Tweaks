package io.github.finkkk.unboundtweaks.space;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteFeedback;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeletePhase;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Refresh;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.RenewRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Snapshot;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.StationRow;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.StationStatus;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.emitter.EmitterRules;
import me.moltea.unbound.space.station.own.OwnBuilder;
import me.moltea.unbound.space.station.own.OwnDismantle;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * 全服太空站信息聚合、“太空站管理终端”服务端逻辑以及 OP 远程删除指令入口。
 * <p>
 * <ul>
 *   <li>所有玩家均可查看全服太空站的公开轨道信息（所属星球、槽位占用、太空坐标、站主、等级、模块/成员/停船数与状态）；</li>
 *   <li>敏感字段（地面轨道发射器坐标）在服务端严格按权限裁剪：仅站主、团队成员及服务器 OP 可见；</li>
 *   <li>远程删除空间站严格限定仅 OP / 控制台可用，先临时加载目标区块并执行完整 Unbound 拆解前校验，通过后再彻底清除并释放区块。</li>
 * </ul>
 */
public final class StationManager {
    private static final ServerAccess.Cooldowns REQUEST_COOLDOWNS =
            new ServerAccess.Cooldowns(TimeUnit.MILLISECONDS.toNanos(300));
    private static final ResourceLocation OVERWORLD_ID = Level.OVERWORLD.location();
    private static volatile Consumer<Snapshot> clientSnapshotHandler = packet -> {};
    private static volatile Consumer<DeleteFeedback> clientFeedbackHandler = packet -> {};

    private StationManager() {}

    public static void register() {
        StationDeleter.register();
        NeoForge.EVENT_BUS.addListener(StationManager::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(StationManager::onServerStopped);
    }

    public static void installClientHandlers(Consumer<Snapshot> snapshotHandler,
                                             Consumer<DeleteFeedback> feedbackHandler) {
        clientSnapshotHandler = snapshotHandler != null ? snapshotHandler : packet -> {};
        clientFeedbackHandler = feedbackHandler != null ? feedbackHandler : packet -> {};
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToClient(Snapshot.TYPE, Snapshot.STREAM_CODEC, StationManager::receiveSnapshot);
        registrar.playToClient(DeleteFeedback.TYPE, DeleteFeedback.STREAM_CODEC, StationManager::receiveDeleteFeedback);
        registrar.playToServer(Refresh.TYPE, Refresh.STREAM_CODEC, StationManager::receiveRefresh);
        registrar.playToServer(DeleteRequest.TYPE, DeleteRequest.STREAM_CODEC, StationManager::receiveDeleteRequest);
        registrar.playToServer(RenewRequest.TYPE, RenewRequest.STREAM_CODEC, StationManager::receiveRenewRequest);
    }

    /**
     * 注册 {@code /unboundtweaks station ...} 管理员指令子树（仅 OP / 控制台可执行）。
     */
    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("station")
                .requires(ServerAccess::canConfigure)
                .then(Commands.literal("list").executes(StationManager::listStationsCommand))
                .then(Commands.literal("limit")
                        .executes(StationManager::describeStationLimitCommand)
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(StationManager::updateStationLimitCommand)))
                .then(StationLeaseManager.commandNode())
                .then(StationBuildGuard.commandNode())
                .then(Commands.literal("cleanup")
                        .then(Commands.literal("enabled")
                                .executes(StationManager::describePostDeleteCleanupCommand)
                                .then(Commands.argument("enabled", BoolArgumentType.bool())
                                        .executes(StationManager::updatePostDeleteCleanupCommand)))
                        .then(Commands.argument("bodyId", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    List<String> bodyIds = new ArrayList<>();
                                    for (var spaceKey : SpaceMap.spaces()) {
                                        for (SpaceMap.Body body : SpaceMap.bodies(spaceKey)) {
                                            if (body != null && EmitterRules.slots(body) > 0) {
                                                bodyIds.add(body.id());
                                            }
                                        }
                                    }
                                    bodyIds.sort(String::compareTo);
                                    return SharedSuggestionProvider.suggest(bodyIds, builder);
                                })
                                .executes(context -> cleanupSlotCommand(context, 0))
                                .then(Commands.argument("slot", IntegerArgumentType.integer(0, 7))
                                        .executes(context -> cleanupSlotCommand(
                                                context, IntegerArgumentType.getInteger(context, "slot"))))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("stationId", StringArgumentType.string())
                                .suggests((context, builder) -> {
                                    MinecraftServer server = context.getSource().getServer();
                                    List<String> ids = new ArrayList<>();
                                    for (OwnStation station : OwnStations.of(server).all()) {
                                        ids.add(station.id());
                                    }
                                    ids.sort(String::compareTo);
                                    return SharedSuggestionProvider.suggest(ids, builder);
                                })
                                .executes(context -> deleteStationCommand(context, StationDeleter.DeleteMode.STANDARD))
                                .then(Commands.literal("force")
                                        .executes(context -> deleteStationCommand(context, StationDeleter.DeleteMode.FORCE_WARNINGS)))
                                .then(Commands.literal("unconditional")
                                        .executes(context -> deleteStationCommand(context, StationDeleter.DeleteMode.UNCONDITIONAL)))));
    }

    private static int describeStationLimitCommand(CommandContext<CommandSourceStack> context) {
        boolean limited = TweaksConfig.options().limitOneStationPerPlayer();
        Component state = Component.translatable(limited
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.station_limit.command.current", state),
                false
        );
        return 1;
    }

    private static int updateStationLimitCommand(CommandContext<CommandSourceStack> context) {
        boolean limited = BoolArgumentType.getBool(context, "enabled");
        TweaksConfig.setLimitOneStationPerPlayer(limited);
        Component state = Component.translatable(limited
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.station_limit.command.updated", state),
                true
        );
        return 1;
    }

    /**
     * 在全服所有星系、所有星球中查找指定玩家作为站主（owner）已拥有的任意一座太空站。
     */
    public static OwnStation findOwnedStation(MinecraftServer server, UUID ownerId) {
        if (server == null || ownerId == null) {
            return null;
        }
        for (OwnStation station : OwnStations.of(server).all()) {
            if (ownerId.equals(station.owner())) {
                return station;
            }
        }
        return null;
    }

    /**
     * 判断玩家是否豁免“全服单玩家限建 1 座太空站”规则：所有 OP 管理员均自动豁免。
     */
    public static boolean isStationLimitExempt(MinecraftServer server, UUID playerId, ServerPlayer onlinePlayer) {
        if (onlinePlayer != null) {
            return ServerAccess.isOperator(onlinePlayer);
        }
        if (server == null || playerId == null) {
            return false;
        }
        ServerPlayer found = server.getPlayerList().getPlayer(playerId);
        if (found != null) {
            return ServerAccess.isOperator(found);
        }
        var cache = server.getProfileCache();
        if (cache != null) {
            GameProfile profile = cache.get(playerId).orElse(null);
            if (profile != null && server.getPlayerList().isOp(profile)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 服务端底层兜底校验：判断 {@code ownerId} 是否允许再新建一座太空站（覆盖全服所有星系与星球，OP 豁免）。
     */
    public static boolean canReserveAnotherStation(MinecraftServer server, UUID ownerId) {
        if (server == null || ownerId == null || !TweaksConfig.options().limitOneStationPerPlayer()) {
            return true;
        }
        if (isStationLimitExempt(server, ownerId, null)) {
            return true;
        }
        return findOwnedStation(server, ownerId) == null;
    }

    /**
     * 在轨道发射台投料与发射建站前调用：若普通玩家全服已拥有 1 座太空站则拒绝并发送鼓励团队共建的醒目提示。
     */
    public static boolean checkAndNotifySingleStationLimit(ServerPlayer player, UUID targetOwnerId) {
        if (player == null || !TweaksConfig.options().limitOneStationPerPlayer()) {
            return true;
        }
        // 发起操作者为 OP 时直接豁免，允许管理员自由建站测试或搭建公共设施。
        if (ServerAccess.isOperator(player)) {
            return true;
        }
        MinecraftServer server = player.serverLevel().getServer();
        UUID ownerId = targetOwnerId != null ? targetOwnerId : player.getUUID();
        if (isStationLimitExempt(server, ownerId, ownerId.equals(player.getUUID()) ? player : null)) {
            return true;
        }
        OwnStation existing = findOwnedStation(server, ownerId);
        if (existing == null) {
            return true;
        }

        Component noticeMsg = Component.translatable(
                "unboundtweaks.station_limit.reached_notice",
                existing.displayName()
        );
        Component chatLine1 = Component.translatable(
                "unboundtweaks.station_limit.reached_chat",
                existing.displayName(), existing.id()
        ).withStyle(ChatFormatting.RED, ChatFormatting.BOLD);
        Component chatLine2 = Component.translatable("unboundtweaks.station_limit.team_encourage")
                .withStyle(ChatFormatting.AQUA);

        Notice.send(player, Notice.Kind.DENY, noticeMsg);
        player.sendSystemMessage(chatLine1);
        player.sendSystemMessage(chatLine2);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.8F, 0.9F);
        return false;
    }

    private static int describePostDeleteCleanupCommand(CommandContext<CommandSourceStack> context) {
        boolean enabled = TweaksConfig.options().stationPostDeleteAreaCleanup();
        Component state = Component.translatable(enabled
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.station_cleanup.command.current", state),
                false
        );
        return 1;
    }

    private static int updatePostDeleteCleanupCommand(CommandContext<CommandSourceStack> context) {
        boolean enabled = BoolArgumentType.getBool(context, "enabled");
        TweaksConfig.setStationPostDeleteAreaCleanup(enabled);
        Component state = Component.translatable(enabled
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.station_cleanup.command.updated", state),
                true
        );
        return 1;
    }

    private static int cleanupSlotCommand(CommandContext<CommandSourceStack> context, int slot) {
        CommandSourceStack source = context.getSource();
        if (!ServerAccess.canConfigure(source)) {
            source.sendFailure(Component.translatable("unboundtweaks.station_delete.op_only"));
            return 0;
        }
        MinecraftServer server = source.getServer();
        String bodyId = StringArgumentType.getString(context, "bodyId").trim();
        SpaceMap.Body body = SpaceMap.byId(bodyId);
        if (body == null || EmitterRules.slots(body) <= 0 || slot < 0 || slot >= EmitterRules.slots(body)) {
            source.sendFailure(Component.translatable("unboundtweaks.station_cleanup.command.invalid_target", bodyId, slot));
            return 0;
        }
        String stationId = OwnStation.id(body.id(), slot);
        ServerPlayer actor = source.getEntity() instanceof ServerPlayer player ? player : null;
        UUID actorId = actor != null ? actor.getUUID() : null;

        StationResidueCleaner.ManualCleanupResult result = StationResidueCleaner.scheduleManualSlotCleanup(
                server, body, slot, clearedBlocks -> sendCommandInfo(
                        server, source, actorId,
                        Component.translatable("unboundtweaks.station_cleanup.command.succeeded", stationId, clearedBlocks)
                                .withStyle(ChatFormatting.GREEN)
                ));
        return switch (result) {
            case STARTED -> {
                sendCommandInfo(server, source, actorId,
                        Component.translatable("unboundtweaks.station_cleanup.command.started", stationId)
                                .withStyle(ChatFormatting.YELLOW));
                yield 1;
            }
            case OCCUPIED_BY_LIVE_STATION -> {
                source.sendFailure(Component.translatable("unboundtweaks.station_cleanup.command.occupied", stationId));
                yield 0;
            }
            case STILL_DISMANTLING -> {
                source.sendFailure(Component.translatable("unboundtweaks.station_cleanup.command.dismantling", stationId));
                yield 0;
            }
            case ALREADY_CLEANING -> {
                source.sendFailure(Component.translatable("unboundtweaks.station_cleanup.command.already_running", stationId));
                yield 0;
            }
            case NO_SPACE_LEVEL -> {
                source.sendFailure(Component.translatable("unboundtweaks.station_delete.no_space_level", stationId));
                yield 0;
            }
            case INVALID_TARGET -> {
                source.sendFailure(Component.translatable("unboundtweaks.station_cleanup.command.invalid_target", bodyId, slot));
                yield 0;
            }
        };
    }

    private static int listStationsCommand(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        List<OwnStation> stations = new ArrayList<>(OwnStations.of(server).all());
        if (stations.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("unboundtweaks.station_delete.command.list_empty")
                    .withStyle(ChatFormatting.GRAY), false);
            return 0;
        }
        stations.sort(Comparator.comparing(OwnStation::body)
                .thenComparingInt(OwnStation::slot)
                .thenComparing(station -> station.id()));
        source.sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_delete.command.list_header", stations.size())
                .withStyle(ChatFormatting.GOLD), false);
        for (OwnStation station : stations) {
            StationStatus status = resolveStatus(server, station);
            String ownerName = station.ownerName() == null || station.ownerName().isBlank() ? "?" : station.ownerName();
            source.sendSuccess(() -> Component.translatable(
                    "unboundtweaks.station_delete.command.list_entry",
                    station.id(),
                    station.displayName(),
                    ownerName,
                    station.body(),
                    station.slot() + 1,
                    Component.translatable(status.translationKey())
            ), false);
        }
        return stations.size();
    }

    private static int deleteStationCommand(CommandContext<CommandSourceStack> context, StationDeleter.DeleteMode mode) {
        CommandSourceStack source = context.getSource();
        if (!ServerAccess.canConfigure(source)) {
            source.sendFailure(Component.translatable("unboundtweaks.station_delete.op_only"));
            return 0;
        }
        MinecraftServer server = source.getServer();
        String stationId = StringArgumentType.getString(context, "stationId").trim();
        ServerPlayer actor = source.getEntity() instanceof ServerPlayer player ? player : null;
        UUID actorId = actor != null ? actor.getUUID() : null;
        String actorName = actor != null ? actor.getGameProfile().getName() : source.getTextName();

        final int[] result = {0};
        StationDeleter.requestDelete(server, stationId, actor, actorName, mode, false,
                new StationDeleter.DeleteListener() {
                    @Override
                    public void onStarted(String id, Component stationName) {
                        result[0] = 1;
                        sendCommandInfo(server, source, actorId,
                                Component.translatable("unboundtweaks.station_delete.started", stationName, id)
                                        .withStyle(ChatFormatting.YELLOW));
                    }

                    @Override
                    public void onWarnings(String id, Component stationName, List<Component> warnings) {
                        sendCommandInfo(server, source, actorId,
                                Component.translatable("unboundtweaks.station_delete.warnings_header",
                                        stationName, id, warnings.size()).withStyle(ChatFormatting.GOLD));
                        for (Component warning : warnings) {
                            sendCommandInfo(server, source, actorId,
                                    Component.translatable("unboundtweaks.station_delete.reason_line", warning)
                                            .withStyle(ChatFormatting.YELLOW));
                        }
                        sendCommandInfo(server, source, actorId,
                                Component.translatable("unboundtweaks.station_delete.command.force_hint", id)
                                        .withStyle(ChatFormatting.AQUA));
                    }

                    @Override
                    public void onBlocked(String id, Component stationName, List<Component> reasons) {
                        sendCommandFailure(server, source, actorId,
                                Component.translatable("unboundtweaks.station_delete.blocked_header",
                                        stationName, id, reasons.size()));
                        for (Component reason : reasons) {
                            sendCommandFailure(server, source, actorId,
                                    Component.translatable("unboundtweaks.station_delete.reason_line", reason));
                        }
                    }

                    @Override
                    public void onSucceeded(String id, Component stationName) {
                        sendCommandInfo(server, source, actorId,
                                Component.translatable("unboundtweaks.station_delete.succeeded", stationName, id)
                                        .withStyle(ChatFormatting.GREEN));
                    }

                    @Override
                    public void onFailed(String id, Component reason) {
                        sendCommandFailure(server, source, actorId, reason);
                    }
                });
        return result[0];
    }

    private static void sendCommandInfo(MinecraftServer server, CommandSourceStack source,
                                        UUID actorId, Component message) {
        if (actorId != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(actorId);
            if (player != null && !player.hasDisconnected()) {
                player.sendSystemMessage(message);
            }
            return;
        }
        source.sendSuccess(() -> message, false);
    }

    private static void sendCommandFailure(MinecraftServer server, CommandSourceStack source,
                                           UUID actorId, Component message) {
        if (actorId != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(actorId);
            if (player != null && !player.hasDisconnected()) {
                player.sendSystemMessage(message.copy().withStyle(ChatFormatting.RED));
            }
            return;
        }
        source.sendFailure(message);
    }

    public static void openTerminal(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.hasDisconnected()) {
            return;
        }
        if (!player.connection.hasChannel(Snapshot.TYPE)) {
            player.displayClientMessage(
                    Component.translatable("unboundtweaks.station_terminal.channel").withStyle(ChatFormatting.RED),
                    false
            );
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        if (!REQUEST_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
            return;
        }
        PacketDistributor.sendToPlayer(player, buildSnapshot(player, true));
    }

    public static Snapshot buildSnapshot(ServerPlayer player, boolean openScreen) {
        return buildSnapshot(
                player.serverLevel().getServer(),
                player.getUUID(),
                ServerAccess.isOperator(player),
                openScreen
        );
    }

    /**
     * 按观察者 UUID 与 OP 身份构建全服太空站快照；便于自动化测试直接验证脱敏边界。
     */
    static Snapshot buildSnapshot(MinecraftServer server, UUID viewerId, boolean viewerIsOp, boolean openScreen) {
        Collection<OwnStation> all = OwnStations.of(server).all();
        Map<String, Integer> usedByBody = new HashMap<>();
        record RankedStation(OwnStation station, boolean member) {}
        List<RankedStation> ranked = new ArrayList<>(all.size());
        int myStations = 0;
        for (OwnStation station : all) {
            usedByBody.merge(station.body(), 1, Integer::sum);
            boolean member = viewerId != null && station.member(viewerId);
            if (member) {
                myStations++;
            }
            ranked.add(new RankedStation(station, member));
        }

        ranked.sort(Comparator
                .comparing((RankedStation entry) -> !entry.member())
                .thenComparing(entry -> entry.station().body())
                .thenComparingInt(entry -> entry.station().slot())
                .thenComparing(entry -> entry.station().id()));
        int sendCount = Math.min(ranked.size(), StationTerminalPackets.MAX_STATIONS);
        List<StationRow> rows = new ArrayList<>(sendCount);
        long now = System.currentTimeMillis();
        boolean leaseEnabled = TweaksConfig.options().stationLeaseEnabled();
        for (int i = 0; i < sendCount; i++) {
            var entry = ranked.get(i);
            OwnStation station = entry.station();
            rows.add(toRow(server, station, usedByBody.getOrDefault(station.body(), 1), viewerId, viewerIsOp,
                    entry.member(), leaseEnabled, now));
        }
        return new Snapshot(openScreen, viewerIsOp, ranked.size(), myStations, sendCount < ranked.size(), rows);
    }

    private static StationRow toRow(MinecraftServer server, OwnStation station, int bodySlotsUsed,
                                    UUID viewerId, boolean viewerIsOp, boolean isMember, boolean leaseEnabled, long now) {
        boolean isOwner = viewerId != null && viewerId.equals(station.owner());
        boolean emitterVisible = viewerIsOp || isMember;

        SpaceMap.Body body = SpaceMap.byId(station.body());
        int bodySlotsTotal = EmitterRules.slots(body);
        ResourceLocation spaceDim = body != null && SpaceMap.spaceOf(body) != null
                ? SpaceMap.spaceOf(body).location()
                : SpaceMap.SOLAR_SYSTEM.location();

        Vec3 center = station.center();
        int spaceX = Mth.floor(center.x);
        int spaceY = Mth.floor(center.y);
        int spaceZ = Mth.floor(center.z);

        int rawLevel = Math.max(0, station.level());
        int displayLevel = rawLevel + 1;
        int moduleCount = countInstalledModules(station.modules());
        int maxModules = resolveMaxModules(rawLevel);
        int teamCount = 1 + (station.team() == null ? 0 : station.team().size());
        int hangarCount = station.hangar() == null ? 0 : station.hangar().size();
        StationStatus status = resolveStatus(server, station);

        boolean hasEmitter = false;
        ResourceLocation emitterDim = OVERWORLD_ID;
        int emitterX = 0;
        int emitterY = 0;
        int emitterZ = 0;
        if (emitterVisible && station.emitter() != null && station.emitter().isPresent()) {
            GlobalPos emitter = station.emitter().get();
            hasEmitter = true;
            emitterDim = emitter.dimension().location();
            BlockPos pos = emitter.pos();
            emitterX = pos.getX();
            emitterY = pos.getY();
            emitterZ = pos.getZ();
        }

        long leaseExpiresAtMillis = leaseEnabled ? StationLeaseManager.expiresAtMillis(server, station) : 0L;
        long leaseRemainingMillis = Math.max(0L, leaseExpiresAtMillis - now);

        return new StationRow(
                station.id(),
                station.body(),
                station.slot(),
                bodySlotsUsed,
                bodySlotsTotal,
                station.title() == null ? "" : station.title(),
                station.ownerName() == null ? "" : station.ownerName(),
                isOwner,
                isMember,
                displayLevel,
                moduleCount,
                maxModules,
                teamCount,
                hangarCount,
                spaceDim,
                spaceX,
                spaceY,
                spaceZ,
                status,
                emitterVisible,
                hasEmitter,
                emitterDim,
                emitterX,
                emitterY,
                emitterZ,
                leaseEnabled,
                leaseRemainingMillis,
                leaseExpiresAtMillis
        );
    }

    private static StationStatus resolveStatus(MinecraftServer server, OwnStation station) {
        String id = station.id();
        if (StationDeleter.isDeleting(server, id) || OwnDismantle.closing(id) || OwnDismantle.locked(id)) {
            return StationStatus.DISMANTLING;
        }
        if (!station.built() || OwnBuilder.building(id) || (station.pending() != null && !station.pending().isEmpty())) {
            return StationStatus.BUILDING;
        }
        return StationStatus.ACTIVE;
    }

    private static int countInstalledModules(Map<String, String> modules) {
        if (modules == null || modules.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (String value : modules.values()) {
            if (value != null && !value.isBlank()) {
                count++;
            }
        }
        return count;
    }

    private static int resolveMaxModules(int rawLevel) {
        try {
            var tier = EmitterRules.tier(rawLevel);
            return tier != null ? Math.max(0, tier.modules()) : 0;
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static void receiveSnapshot(Snapshot packet, IPayloadContext context) {
        context.enqueueWork(() -> clientSnapshotHandler.accept(packet));
    }

    private static void receiveDeleteFeedback(DeleteFeedback packet, IPayloadContext context) {
        context.enqueueWork(() -> clientFeedbackHandler.accept(packet));
    }

    private static void receiveRefresh(Refresh packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.isAlive() || player.hasDisconnected()
                    || !ServerAccess.carriesItem(player, TweaksItems.STATION_TERMINAL.get())) {
                return;
            }
            MinecraftServer server = player.serverLevel().getServer();
            if (!REQUEST_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
                return;
            }
            PacketDistributor.sendToPlayer(player, buildSnapshot(player, false));
        });
    }

    private static void receiveRenewRequest(RenewRequest packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.isAlive() || player.hasDisconnected()
                    || !ServerAccess.carriesItem(player, TweaksItems.STATION_TERMINAL.get())) {
                return;
            }
            MinecraftServer server = player.serverLevel().getServer();
            if (!REQUEST_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
                return;
            }
            if (StationLeaseManager.renewStationFromTerminal(player, packet.stationId())) {
                PacketDistributor.sendToPlayer(player, buildSnapshot(player, false));
            }
        });
    }

    private static void receiveDeleteRequest(DeleteRequest packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.isAlive() || player.hasDisconnected()
                    || !ServerAccess.carriesItem(player, TweaksItems.STATION_TERMINAL.get())) {
                return;
            }
            MinecraftServer server = player.serverLevel().getServer();
            if (!ServerAccess.isOperator(player)) {
                sendFeedbackToPlayer(server, player.getUUID(), new DeleteFeedback(
                        packet.stationId(),
                        DeletePhase.FAILED,
                        Component.translatable("unboundtweaks.station_delete.op_only"),
                        List.of()
                ), false);
                return;
            }
            if (!REQUEST_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
                return;
            }
            UUID playerId = player.getUUID();
            String actorName = player.getGameProfile().getName();
            StationDeleter.requestDelete(server, packet.stationId(), player, actorName, packet.forceWarnings(),
                    new StationDeleter.DeleteListener() {
                        @Override
                        public void onStarted(String id, Component stationName) {
                            sendFeedbackToPlayer(server, playerId, new DeleteFeedback(
                                    id,
                                    DeletePhase.STARTED,
                                    Component.translatable("unboundtweaks.station_delete.started", stationName, id),
                                    List.of()
                            ), true);
                        }

                        @Override
                        public void onWarnings(String id, Component stationName, List<Component> warnings) {
                            sendFeedbackToPlayer(server, playerId, new DeleteFeedback(
                                    id,
                                    DeletePhase.WARNINGS,
                                    Component.translatable("unboundtweaks.station_delete.warnings_header",
                                            stationName, id, warnings.size()),
                                    warnings
                            ), true);
                        }

                        @Override
                        public void onBlocked(String id, Component stationName, List<Component> reasons) {
                            sendFeedbackToPlayer(server, playerId, new DeleteFeedback(
                                    id,
                                    DeletePhase.BLOCKED,
                                    Component.translatable("unboundtweaks.station_delete.blocked_header",
                                            stationName, id, reasons.size()),
                                    reasons
                            ), true);
                        }

                        @Override
                        public void onSucceeded(String id, Component stationName) {
                            sendFeedbackToPlayer(server, playerId, new DeleteFeedback(
                                    id,
                                    DeletePhase.SUCCEEDED,
                                    Component.translatable("unboundtweaks.station_delete.succeeded", stationName, id),
                                    List.of()
                            ), true);
                        }

                        @Override
                        public void onFailed(String id, Component reason) {
                            sendFeedbackToPlayer(server, playerId, new DeleteFeedback(
                                    id,
                                    DeletePhase.FAILED,
                                    reason,
                                    List.of()
                            ), true);
                        }
                    });
        });
    }

    private static void sendFeedbackToPlayer(MinecraftServer server, UUID playerId,
                                             DeleteFeedback feedback, boolean pushSnapshot) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null || player.hasDisconnected()) {
            return;
        }
        boolean hasChannel = player.connection.hasChannel(DeleteFeedback.TYPE);
        if (hasChannel) {
            PacketDistributor.sendToPlayer(player, feedback);
        }
        // 最终结果（受阻 / 失败 / 成功）同步输出到聊天栏；WARNINGS 阶段在终端客户端由弹窗展示，仅在无通道时回退聊天栏。
        if (!hasChannel || (feedback.phase() != DeletePhase.STARTED && feedback.phase() != DeletePhase.WARNINGS)) {
            ChatFormatting color = switch (feedback.phase()) {
                case STARTED, WARNINGS -> ChatFormatting.YELLOW;
                case SUCCEEDED -> ChatFormatting.GREEN;
                case BLOCKED, FAILED -> ChatFormatting.RED;
            };
            ChatFormatting reasonColor = feedback.phase() == DeletePhase.WARNINGS
                    ? ChatFormatting.YELLOW
                    : ChatFormatting.RED;
            player.sendSystemMessage(feedback.summary().copy().withStyle(color));
            for (Component reason : feedback.reasons()) {
                player.sendSystemMessage(Component.translatable("unboundtweaks.station_delete.reason_line", reason)
                        .withStyle(reasonColor));
            }
        }
        if (pushSnapshot && player.connection.hasChannel(Snapshot.TYPE)) {
            PacketDistributor.sendToPlayer(player, buildSnapshot(player, false));
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            REQUEST_COOLDOWNS.clearPlayer(player);
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        REQUEST_COOLDOWNS.clearServer(event.getServer());
    }
}
