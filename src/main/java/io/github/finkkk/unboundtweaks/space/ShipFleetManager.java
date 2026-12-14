package io.github.finkkk.unboundtweaks.space;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.mixin.ShipRecordsAccessor;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Refresh;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipRow;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipStatus;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Snapshot;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.space.ShipCatalog;
import me.moltea.unbound.space.ShipEntity;
import me.moltea.unbound.space.autopilot.Autopilot;
import me.moltea.unbound.space.autopilot.Voyages;
import me.moltea.unbound.space.ship.ShipRecords;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * 服务器星舰数量上限、OP 动态调整指令与“星舰管理终端”服务端状态聚合逻辑。
 * <p>
 * <ul>
 *   <li>通过 Unbound 全局持久化记录 {@link ShipRecords} 跨维度统计星舰（包含未加载区块）；</li>
 *   <li>普通玩家快照严格按本人 UUID 过滤，绝不向普通玩家下发他人星舰坐标；</li>
 *   <li>OP 视角自动获取全服所有玩家的星舰列表，并在客户端支持按舰主、舰名、维度与状态筛选；</li>
 *   <li>对终端打开与刷新请求施加每玩家限流，并在登出/停服时释放状态缓存。</li>
 * </ul>
 */
public final class ShipFleetManager {
    private static final ServerAccess.Cooldowns REQUEST_COOLDOWNS =
            new ServerAccess.Cooldowns(TimeUnit.MILLISECONDS.toNanos(300));
    private static volatile Consumer<Snapshot> clientSnapshotHandler = packet -> {};

    private ShipFleetManager() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(ShipFleetManager::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(ShipFleetManager::onServerStopped);
    }

    public static void installClientHandler(Consumer<Snapshot> handler) {
        clientSnapshotHandler = handler != null ? handler : packet -> {};
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToClient(Snapshot.TYPE, Snapshot.STREAM_CODEC, ShipFleetManager::receiveSnapshot);
        registrar.playToServer(Refresh.TYPE, Refresh.STREAM_CODEC, ShipFleetManager::receiveRefresh);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("ships")
                .requires(ServerAccess::canConfigure)
                .then(Commands.literal("enabled")
                        .executes(context -> reportEnabled(context.getSource(), false))
                        .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(context -> {
                            TweaksConfig.setShipLimitEnabled(BoolArgumentType.getBool(context, "enabled"));
                            return reportEnabled(context.getSource(), true);
                        })))
                .then(Commands.literal("default")
                        .executes(ShipFleetManager::describeDefault)
                        .then(Commands.argument("count", IntegerArgumentType.integer(0, TweaksConfig.MAX_SHIP_LIMIT))
                                .executes(ShipFleetManager::updateDefault)))
                .then(Commands.literal("limit")
                        .executes(ShipFleetManager::describeLimit)
                        .then(Commands.argument("count", IntegerArgumentType.integer(0, TweaksConfig.MAX_SHIP_LIMIT))
                                .executes(ShipFleetManager::updateLimit)))
                .then(Commands.literal("exemptOp")
                        .executes(ShipFleetManager::describeExemptOp)
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ShipFleetManager::updateExemptOp)))
                .then(Commands.literal("quota")
                        .then(Commands.literal("get")
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ShipFleetManager::describePlayerQuota)))
                        .then(Commands.literal("add")
                                .then(Commands.argument("player", EntityArgument.player())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(-TweaksConfig.MAX_SHIP_LIMIT, TweaksConfig.MAX_SHIP_LIMIT))
                                                .executes(ShipFleetManager::addPlayerQuota))))
                        .then(Commands.literal("reset")
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ShipFleetManager::resetPlayerQuota))));
    }

    private static int reportEnabled(CommandSourceStack source, boolean changed) {
        var limits = TweaksConfig.options().shipLimits();
        source.sendSuccess(() -> Component.translatable("unboundtweaks.ships.command.enabled_status",
                exemptStateLabel(limits.enabled()), limits.max()), changed);
        return 1;
    }

    private static int describeDefault(CommandContext<CommandSourceStack> context) {
        var limits = TweaksConfig.options().shipLimits();
        int base = limits.base();
        int max = limits.max();
        context.getSource().sendSuccess(
                () -> max <= 0
                        ? Component.translatable("unboundtweaks.ships.command.default_current_unlimited", base)
                        : Component.translatable("unboundtweaks.ships.command.default_current", base, max),
                false
        );
        return 1;
    }

    private static int updateDefault(CommandContext<CommandSourceStack> context) {
        int base = IntegerArgumentType.getInteger(context, "count");
        TweaksConfig.setDefaultShipsPerPlayer(base);
        int max = TweaksConfig.options().shipLimits().max();
        context.getSource().sendSuccess(
                () -> max <= 0
                        ? Component.translatable("unboundtweaks.ships.command.default_updated_unlimited", base)
                        : Component.translatable("unboundtweaks.ships.command.default_updated", base, max),
                true
        );
        return 1;
    }

    private static int describeLimit(CommandContext<CommandSourceStack> context) {
        var limits = TweaksConfig.options().shipLimits();
        int base = limits.base();
        int limit = limits.max();
        boolean exempt = limits.exemptOps();
        context.getSource().sendSuccess(
                () -> limit <= 0
                        ? Component.translatable("unboundtweaks.ships.command.limit_unlimited",
                                exemptStateLabel(exempt))
                        : Component.translatable("unboundtweaks.ships.command.limit_current_range",
                                base, limit, exemptStateLabel(exempt)),
                false
        );
        return 1;
    }

    private static int updateLimit(CommandContext<CommandSourceStack> context) {
        int limit = IntegerArgumentType.getInteger(context, "count");
        TweaksConfig.setMaxShipsPerPlayer(limit);
        context.getSource().sendSuccess(
                () -> limit <= 0
                        ? Component.translatable("unboundtweaks.ships.command.limit_updated_unlimited")
                        : Component.translatable("unboundtweaks.ships.command.limit_updated", limit),
                true
        );
        return 1;
    }

    private static int describePlayerQuota(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(context, "player");
        MinecraftServer server = target.serverLevel().getServer();
        QuotaStatus status = quotaStatus(server, target.getUUID());
        int owned = countOwnedShips(server, target.getUUID());
        context.getSource().sendSuccess(
                () -> status.maxLimit() <= 0
                        ? Component.translatable("unboundtweaks.ships.command.quota_unlimited",
                                target.getDisplayName(), owned, status.bonusSlots())
                        : Component.translatable("unboundtweaks.ships.command.quota_current",
                                target.getDisplayName(), owned, status.effectiveLimit(),
                                status.baseLimit(), status.bonusSlots(), status.maxLimit(), status.remainingExpandable()),
                false
        );
        return 1;
    }

    private static int addPlayerQuota(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(context, "player");
        int delta = IntegerArgumentType.getInteger(context, "amount");
        MinecraftServer server = target.serverLevel().getServer();
        ShipQuotaData.of(server).addBonusSlots(target.getUUID(), delta);
        QuotaStatus status = quotaStatus(server, target.getUUID());
        context.getSource().sendSuccess(
                () -> status.maxLimit() <= 0
                        ? Component.translatable("unboundtweaks.ships.command.quota_updated_unlimited",
                                target.getDisplayName(), status.bonusSlots())
                        : Component.translatable("unboundtweaks.ships.command.quota_updated",
                                target.getDisplayName(), status.effectiveLimit(), status.maxLimit(),
                                status.bonusSlots(), status.remainingExpandable()),
                true
        );
        return 1;
    }

    private static int resetPlayerQuota(CommandContext<CommandSourceStack> context)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer target = EntityArgument.getPlayer(context, "player");
        MinecraftServer server = target.serverLevel().getServer();
        ShipQuotaData.of(server).setBonusSlots(target.getUUID(), 0);
        QuotaStatus status = quotaStatus(server, target.getUUID());
        context.getSource().sendSuccess(
                () -> status.maxLimit() <= 0
                        ? Component.translatable("unboundtweaks.ships.command.quota_updated_unlimited",
                                target.getDisplayName(), status.bonusSlots())
                        : Component.translatable("unboundtweaks.ships.command.quota_reset",
                                target.getDisplayName(), status.effectiveLimit(), status.maxLimit()),
                true
        );
        return 1;
    }

    private static int describeExemptOp(CommandContext<CommandSourceStack> context) {
        boolean exempt = TweaksConfig.options().shipLimits().exemptOps();
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.ships.command.exempt_current", exemptStateLabel(exempt)),
                false
        );
        return 1;
    }

    private static int updateExemptOp(CommandContext<CommandSourceStack> context) {
        boolean enabled = BoolArgumentType.getBool(context, "enabled");
        TweaksConfig.setShipLimitExemptOps(enabled);
        context.getSource().sendSuccess(
                () -> Component.translatable("unboundtweaks.ships.command.exempt_updated", exemptStateLabel(enabled)),
                true
        );
        return 1;
    }

    private static Component exemptStateLabel(boolean exempt) {
        return Component.translatable(exempt
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
    }

    /**
     * 统计指定玩家名下在全服已登记的星舰总数（包含未加载区块与其他维度）。
     */
    public static int countOwnedShips(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) {
            return 0;
        }
        return countOwnedShips(allShips(ShipRecords.of(server)), playerId);
    }

    private static Collection<ShipRecords.Entry> allShips(ShipRecords records) {
        Map<UUID, ShipRecords.Entry> entries = ((ShipRecordsAccessor) (Object) records).unboundtweaks$entries();
        return entries == null ? List.of() : entries.values();
    }

    private static int countOwnedShips(Collection<ShipRecords.Entry> entries, UUID owner) {
        int count = 0;
        if (owner != null) {
            for (var entry : entries) {
                if (owner.equals(entry.owner())) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 计算指定玩家当前的星舰额度状态（基础额度、已扩容次数、当前生效上限、服务器最高上限与剩余可扩容次数）。
     */
    public static QuotaStatus quotaStatus(MinecraftServer server, UUID playerId) {
        return quotaStatus(server, playerId, TweaksConfig.options().shipLimits());
    }

    private static QuotaStatus quotaStatus(MinecraftServer server, UUID playerId, TweaksConfig.ShipLimits limits) {
        int bonus = server == null || playerId == null ? 0 : ShipQuotaData.of(server).bonusSlots(playerId);
        if (!limits.enforced()) {
            return new QuotaStatus(limits.base(), bonus, 0, 0, 0);
        }
        int maxLimit = limits.max();
        int baseLimit = Math.min(limits.base(), maxLimit);
        int effectiveLimit = Math.min(maxLimit, baseLimit + bonus);
        int remainingExpandable = Math.max(0, maxLimit - effectiveLimit);
        return new QuotaStatus(baseLimit, bonus, effectiveLimit, maxLimit, remainingExpandable);
    }

    /** 在建造和部署星舰前检查额度。关闭限额时跳过星舰记录与额外额度查询。 */
    public static boolean checkAndNotifyBuildLimit(ServerPlayer player) {
        var limits = TweaksConfig.options().shipLimits();
        if (player == null || !limits.enforced() || (limits.exemptOps() && ServerAccess.isOperator(player))) {
            return true;
        }
        MinecraftServer server = player.serverLevel().getServer();
        QuotaStatus status = quotaStatus(server, player.getUUID(), limits);
        int owned = countOwnedShips(server, player.getUUID());
        if (owned < status.effectiveLimit()) {
            return true;
        }
        Component message = (status.remainingExpandable() > 0
                ? Component.translatable("unboundtweaks.ships.limit_reached_expandable",
                        owned, status.effectiveLimit(), status.remainingExpandable(), status.maxLimit())
                : Component.translatable("unboundtweaks.ships.limit_reached",
                        owned, status.effectiveLimit()))
                .withStyle(ChatFormatting.RED);
        Notice.send(player, Notice.Kind.DENY, message);
        player.displayClientMessage(message, false);
        return false;
    }

    /**
     * 玩家手持“星舰扩容许可”右键时调用：若尚未达到服务器最高星舰上限则将玩家额度 +1 并消耗 1 个物品。
     *
     * @return {@code true} 表示扩容成功并已消耗物品，{@code false} 表示未扩容且保留物品。
     */
    public static boolean useQuotaPermit(ServerPlayer player, ItemStack stack) {
        if (player == null || !player.isAlive() || player.hasDisconnected()) {
            return false;
        }
        MinecraftServer server = player.serverLevel().getServer();
        QuotaStatus before = quotaStatus(server, player.getUUID());
        if (before.maxLimit() <= 0) {
            Component message = Component.translatable("unboundtweaks.ships.permit.unlimited")
                    .withStyle(ChatFormatting.YELLOW);
            Notice.send(player, Notice.Kind.HINT, message);
            player.displayClientMessage(message, false);
            return false;
        }
        if (before.remainingExpandable() <= 0) {
            Component message = Component.translatable("unboundtweaks.ships.permit.at_max",
                    before.effectiveLimit(), before.maxLimit())
                    .withStyle(ChatFormatting.RED);
            Notice.send(player, Notice.Kind.DENY, message);
            player.displayClientMessage(message, false);
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.7F, 1.0F);
            return false;
        }

        ShipQuotaData.of(server).addBonusSlots(player.getUUID(), 1);
        stack.consume(1, player);
        QuotaStatus after = quotaStatus(server, player.getUUID());
        Component message = (after.remainingExpandable() > 0
                ? Component.translatable("unboundtweaks.ships.permit.expanded",
                        after.effectiveLimit(), after.maxLimit(), after.remainingExpandable())
                : Component.translatable("unboundtweaks.ships.permit.expanded_max",
                        after.effectiveLimit(), after.maxLimit()))
                .withStyle(ChatFormatting.GREEN);
        Notice.send(player, Notice.Kind.DONE, message);
        player.displayClientMessage(message, false);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.65F, 1.35F);
        return true;
    }

    public record QuotaStatus(
            int baseLimit,
            int bonusSlots,
            int effectiveLimit,
            int maxLimit,
            int remainingExpandable
    ) {}

    /**
     * 玩家手持“星舰管理终端”右键时调用，推送其名下星舰快照并打开管理界面。
     */
    public static void openTerminal(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.hasDisconnected()) {
            return;
        }
        if (!player.connection.hasChannel(Snapshot.TYPE)) {
            player.displayClientMessage(
                    Component.translatable("unboundtweaks.ship_terminal.channel").withStyle(ChatFormatting.RED),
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

    /**
     * 为指定玩家组装星舰管理快照：普通玩家仅包含本人名下星舰，OP 包含全服所有星舰。
     */
    public static Snapshot buildSnapshot(ServerPlayer player, boolean openScreen) {
        return buildSnapshot(
                player.serverLevel().getServer(),
                player.getUUID(),
                ServerAccess.isOperator(player),
                openScreen
        );
    }

    /**
     * 按观察者 UUID 与 OP 身份构建星舰终端快照；便于自动化测试直接验证普通玩家与 OP 的权限隔离边界。
     */
    static Snapshot buildSnapshot(MinecraftServer server, UUID viewerId, boolean viewerIsOp, boolean openScreen) {
        var limits = TweaksConfig.options().shipLimits();
        int limit = 0;
        if (limits.enforced()) {
            int allowed = quotaStatus(server, viewerId, limits).effectiveLimit();
            limit = allowed == 0 ? Snapshot.ZERO_QUOTA : allowed;
        }
        boolean exempt = limits.enforced() && limits.exemptOps() && viewerIsOp;
        ShipRecords records = ShipRecords.of(server);

        Collection<ShipRecords.Entry> visibleEntries;
        int totalOwned;
        if (viewerIsOp) {
            visibleEntries = allShips(records);
            totalOwned = countOwnedShips(visibleEntries, viewerId);
        } else {
            List<ShipRecords.Entry> owned = viewerId == null ? List.of() : records.ownedBy(viewerId);
            visibleEntries = owned;
            totalOwned = owned.size();
        }
        int totalVisible = visibleEntries.size();

        record RankedShip(ShipRecords.Entry entry, ShipEntity live, ShipStatus status) {}
        List<RankedShip> ranked = new ArrayList<>(totalVisible);
        for (ShipRecords.Entry entry : visibleEntries) {
            ShipEntity live = liveShip(server, entry);
            ranked.add(new RankedShip(entry, live, resolveStatus(server, entry.ship(), live)));
        }
        // 已加载/活跃星舰优先显示，同状态按最近活跃时间倒序排列。
        ranked.sort(Comparator
                .comparingInt((RankedShip r) -> r.status().sortPriority())
                .thenComparing(Comparator.comparingLong((RankedShip r) -> r.entry().seen()).reversed())
                .thenComparing(r -> r.entry().ship()));

        boolean truncated = ranked.size() > ShipTerminalPackets.MAX_SHIPS;
        int sendCount = Math.min(ranked.size(), ShipTerminalPackets.MAX_SHIPS);
        List<ShipRow> rows = new ArrayList<>(sendCount);
        for (int i = 0; i < sendCount; i++) {
            var ship = ranked.get(i);
            rows.add(toRow(server, ship.entry(), ship.live(), ship.status(), viewerId));
        }
        return new Snapshot(openScreen, viewerIsOp, limit, exempt, totalOwned, totalVisible, truncated, rows);
    }

    private static ShipEntity liveShip(MinecraftServer server, ShipRecords.Entry entry) {
        UUID shipId = entry.ship();
        ServerLevel targetLevel = server.getLevel(entry.dimension());
        if (targetLevel != null) {
            Entity entity = targetLevel.getEntity(shipId);
            if (entity instanceof ShipEntity found && !found.isRemoved()) {
                return found;
            }
        }
        ShipEntity voyageLive = Voyages.of(server).live(shipId);
        return voyageLive != null && !voyageLive.isRemoved() ? voyageLive : null;
    }

    private static ShipRow toRow(MinecraftServer server, ShipRecords.Entry entry, ShipEntity live,
                                 ShipStatus status, UUID viewerId) {
        UUID shipId = entry.ship();
        Vec3 pos = live != null ? live.position() : entry.pos();
        String customName = live != null && live.hasCustomName() && live.getCustomName() != null
                ? live.getCustomName().getString()
                : "";
        UUID ownerId = entry.owner();
        boolean isMine = viewerId != null && viewerId.equals(ownerId);
        String ownerName = resolveOwnerName(server, entry, ownerId);
        int shipClass = live != null ? live.kit().shipClass() : entry.shipClass();
        String classLetter = resolveClassLetter(shipClass);
        int moduleCount = countInstalledModules(live != null ? live.kit().moduleIds() : entry.modules());
        int cargoUsed = countCargoUsed(server, shipId);

        return new ShipRow(
                shipId,
                entry.form(),
                customName,
                ownerName,
                isMine,
                classLetter,
                (live != null ? live.level().dimension() : entry.dimension()).location(),
                Mth.floor(pos.x),
                Mth.floor(pos.y),
                Mth.floor(pos.z),
                status,
                moduleCount,
                cargoUsed
        );
    }

    private static String resolveOwnerName(MinecraftServer server, ShipRecords.Entry entry, UUID ownerId) {
        String recorded = entry.ownerName();
        if (recorded != null && !recorded.isBlank()) {
            return recorded;
        }
        if (ownerId == null) {
            return "";
        }
        ServerPlayer online = server.getPlayerList().getPlayer(ownerId);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        var cache = server.getProfileCache();
        if (cache != null) {
            return cache.get(ownerId).map(profile -> profile.getName()).orElse("");
        }
        return "";
    }

    private static ShipStatus resolveStatus(MinecraftServer server, UUID shipId, ShipEntity live) {
        if (live != null && live.kit().wrecked()) {
            return ShipStatus.WRECKED;
        }
        if (live != null && live.pilot() != null) {
            return ShipStatus.PILOTED;
        }
        if (Voyages.voyageOf(server, shipId) != null || (live != null && Autopilot.active(live))) {
            return ShipStatus.AUTOPILOT;
        }
        if (live != null) {
            if (live.landed()) {
                return ShipStatus.PARKED;
            }
            if (live.inSpace()) {
                return ShipStatus.ADRIFT;
            }
            return ShipStatus.LOADED;
        }
        return ShipStatus.UNLOADED;
    }

    private static String resolveClassLetter(int shipClass) {
        try {
            var tier = ShipCatalog.shipClass(shipClass);
            if (tier != null && tier.letter() != null && !tier.letter().isBlank()) {
                return tier.letter();
            }
        } catch (RuntimeException ignored) {
            // 未知等级编号时回退到数字展示，避免异常阻断终端打开。
        }
        return String.valueOf(shipClass);
    }

    /**
     * Unbound 的 {@code ShipKit.moduleIds()} 是固定长度 9 的槽位列表（空槽用空字符串占位），
     * 因此必须按非空白元素计数才是真实已装模块数。
     */
    static int countInstalledModules(List<String> moduleIds) {
        if (moduleIds == null || moduleIds.isEmpty()) {
            return 0;
        }
        int installed = 0;
        for (String id : moduleIds) {
            if (id != null && !id.isBlank()) {
                installed++;
            }
        }
        return installed;
    }

    private static int countCargoUsed(MinecraftServer server, UUID shipId) {
        Container hold = ShipRecords.hold(server, shipId);
        int used = 0;
        for (int i = 0; i < hold.getContainerSize(); i++) {
            if (!hold.getItem(i).isEmpty()) {
                used++;
            }
        }
        return used;
    }

    private static void receiveSnapshot(Snapshot packet, IPayloadContext context) {
        context.enqueueWork(() -> clientSnapshotHandler.accept(packet));
    }

    private static void receiveRefresh(Refresh packet, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.isAlive() || player.hasDisconnected()
                    || !ServerAccess.carriesItem(player, TweaksItems.SHIP_TERMINAL.get())) {
                return;
            }
            MinecraftServer server = player.serverLevel().getServer();
            if (!REQUEST_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
                return;
            }
            PacketDistributor.sendToPlayer(player, buildSnapshot(player, false));
        });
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
