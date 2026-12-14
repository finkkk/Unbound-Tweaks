package io.github.finkkk.unboundtweaks.space;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.github.finkkk.unboundtweaks.ServerAccess;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.Collection;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import me.moltea.unbound.api.space.Space;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.DispensibleContainerItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/** 校验太空中的方块和流体放置，并向客户端提供相同的空间站边界。 */
public final class StationBuildGuard {
    /** 超出这段距离只提示放置失败，避免闪显远处空间站的边界。 */
    public static final double GUARD_HALO = 128.0;

    private static final ServerAccess.Cooldowns NOTIFY_COOLDOWNS =
            new ServerAccess.Cooldowns(TimeUnit.MILLISECONDS.toNanos(1200));
    private static volatile Consumer<BoundsSync> clientSyncHandler = packet -> {};
    private static volatile Consumer<BoundaryFlash> clientFlashHandler = packet -> {};

    private StationBuildGuard() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, StationBuildGuard::onBlockPlace);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, StationBuildGuard::onBlockMultiPlace);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, StationBuildGuard::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(StationBuildGuard::onPlayerLoggedIn);
        NeoForge.EVENT_BUS.addListener(StationBuildGuard::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(StationBuildGuard::onServerStopped);
    }

    public static void installClientHandlers(Consumer<BoundsSync> syncHandler, Consumer<BoundaryFlash> flashHandler) {
        clientSyncHandler = syncHandler != null ? syncHandler : packet -> {};
        clientFlashHandler = flashHandler != null ? flashHandler : packet -> {};
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToClient(BoundsSync.TYPE, BoundsSync.STREAM_CODEC, StationBuildGuard::receiveBoundsSync);
        registrar.playToClient(BoundaryFlash.TYPE, BoundaryFlash.STREAM_CODEC, StationBuildGuard::receiveBoundaryFlash);
    }

    /** 返回整数对齐、上界不含端点的建造区域。高度限制取自空间站所在维度。 */
    public static AABB computeAllowedBox(Level level, OwnStation station, int radius) {
        Vec3 center = station.center();
        int cx = Mth.floor(center.x);
        int cy = Mth.floor(center.y);
        int cz = Mth.floor(center.z);
        int safeRadius = Math.max(1, radius);

        double minX = cx - safeRadius;
        double maxX = cx + safeRadius;
        double minZ = cz - safeRadius;
        double maxZ = cz + safeRadius;
        double minY = cy - safeRadius;
        double maxY = cy + safeRadius;

        if (level != null) {
            minY = Mth.clamp(minY, level.getMinBuildHeight(), level.getMaxBuildHeight());
            maxY = Mth.clamp(maxY, level.getMinBuildHeight(), level.getMaxBuildHeight());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /** 判断某格坐标是否处于边界箱内部（左闭右开对齐方块坐标）。 */
    public static boolean isBlockInside(AABB box, BlockPos pos) {
        return pos.getX() >= box.minX && pos.getX() < box.maxX
                && pos.getY() >= box.minY && pos.getY() < box.maxY
                && pos.getZ() >= box.minZ && pos.getZ() < box.maxZ;
    }

    /** 判断空间站是否位于指定太空维度。 */
    public static boolean stationInDimension(OwnStation station, ResourceKey<Level> dimension) {
        if (station == null || dimension == null) {
            return false;
        }
        SpaceMap.Body body = SpaceMap.byId(station.body());
        if (body == null) {
            return false;
        }
        ResourceKey<Level> stationSpace = SpaceMap.spaceOf(body);
        return dimension.equals(stationSpace);
    }

    /** 太空维度放置校验结果。 */
    public record PlacementCheck(boolean blocked, OwnStation nearbyStation) {
        public static final PlacementCheck ALLOWED = new PlacementCheck(false, null);
        public static final PlacementCheck BLOCKED_SPACE_WIDE = new PlacementCheck(true, null);

        public static PlacementCheck blockedNearStation(OwnStation station) {
            return new PlacementCheck(true, station);
        }
    }

    /**
     * 服务端检查某坐标在太空维度中是否允许放置方块：
     * <ul>
     *   <li>若处于任意玩家太空站的固定正方体范围内 -> 放行；</li>
     *   <li>否则整个太空维度内一律拦截（若位于某玩家站 {@link #GUARD_HALO} 范围内，附带该站用于客户端结界闪显）。</li>
     * </ul>
     */
    public static PlacementCheck checkPlacement(ServerLevel level, BlockPos pos) {
        var opt = TweaksConfig.options();
        if (!opt.stationBuildLimitEnabled() || !Space.isSpace(level)) {
            return PlacementCheck.ALLOWED;
        }
        MinecraftServer server = level.getServer();
        Collection<OwnStation> all = OwnStations.of(server).all();
        if (all.isEmpty()) {
            return PlacementCheck.BLOCKED_SPACE_WIDE;
        }

        ResourceKey<Level> dim = level.dimension();
        int radius = opt.stationBuildRadius();
        // The guard halo is a box. An axis-aligned prefilter keeps its diagonal corners reachable.
        double roughReach = radius + GUARD_HALO + 2.0;

        OwnStation nearest = null;
        double bestDistSq = Double.MAX_VALUE;
        double px = pos.getX() + 0.5;
        double py = pos.getY() + 0.5;
        double pz = pos.getZ() + 0.5;

        for (OwnStation station : all) {
            Vec3 c = station.center();
            if (Math.abs(px - c.x) > roughReach || Math.abs(pz - c.z) > roughReach
                    || !stationInDimension(station, dim)) {
                continue;
            }

            AABB allowed = computeAllowedBox(level, station, radius);
            if (isBlockInside(allowed, pos)) {
                return PlacementCheck.ALLOWED;
            }
            AABB guardZone = allowed.inflate(GUARD_HALO);
            if (isBlockInside(guardZone, pos)) {
                double distSq = distanceSqToBox(allowed, px, py, pz);
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    nearest = station;
                }
            }
        }
        return nearest != null
                ? PlacementCheck.blockedNearStation(nearest)
                : PlacementCheck.BLOCKED_SPACE_WIDE;
    }

    static double distanceSqToBox(AABB box, double x, double y, double z) {
        double dx = x < box.minX ? box.minX - x : (x > box.maxX ? x - box.maxX : 0.0);
        double dy = y < box.minY ? box.minY - y : (y > box.maxY ? y - box.maxY : 0.0);
        double dz = z < box.minZ ? box.minZ - z : (z > box.maxZ ? z - box.maxZ : 0.0);
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean isExempt(Player player) {
        return player instanceof ServerPlayer sp
                && TweaksConfig.options().stationBuildLimitExemptOps()
                && ServerAccess.isOperator(sp);
    }

    private static void notifyViolation(ServerPlayer player, OwnStation station, BlockPos pos) {
        if (player.isFakePlayer()) {
            return;
        }
        MinecraftServer server = player.serverLevel().getServer();
        if (!NOTIFY_COOLDOWNS.tryAcquire(server, player.getUUID(), System.nanoTime())) {
            return;
        }
        if (station != null && player.connection.hasChannel(BoundaryFlash.TYPE)) {
            PacketDistributor.sendToPlayer(player, new BoundaryFlash(station.id(), pos));
        }
        Component msg = station != null
                ? Component.translatable("unboundtweaks.station_bounds.blocked", station.displayName())
                        .withStyle(ChatFormatting.RED)
                : Component.translatable("unboundtweaks.station_bounds.blocked_space_wide")
                        .withStyle(ChatFormatting.RED);
        Notice.send(player, Notice.Kind.DENY, msg);
        player.displayClientMessage(msg, true);
        player.level().playSound(
                null,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                SoundEvents.NOTE_BLOCK_BASS.value(),
                SoundSource.BLOCKS,
                0.7F,
                0.75F
        );
    }

    private static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled() || event instanceof BlockEvent.EntityMultiPlaceEvent
                || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event.getEntity() instanceof Player player && isExempt(player)) {
            return;
        }
        PlacementCheck check = checkPlacement(level, event.getPos());
        if (check.blocked()) {
            event.setCanceled(true);
            if (event.getEntity() instanceof ServerPlayer sp) {
                notifyViolation(sp, check.nearbyStation(), event.getPos());
            }
        }
    }

    private static void onBlockMultiPlace(BlockEvent.EntityMultiPlaceEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (event.getEntity() instanceof Player player && isExempt(player)) {
            return;
        }
        for (BlockSnapshot snapshot : event.getReplacedBlockSnapshots()) {
            PlacementCheck check = checkPlacement(level, snapshot.getPos());
            if (check.blocked()) {
                event.setCanceled(true);
                if (event.getEntity() instanceof ServerPlayer sp) {
                    notifyViolation(sp, check.nearbyStation(), snapshot.getPos());
                }
                return;
            }
        }
    }

    private static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        // Normal blocks fire a placement event and buckets are checked at their actual destination.
        var item = event.getItemStack().getItem();
        if (!(item instanceof DispensibleContainerItem) || item instanceof BucketItem) {
            return;
        }
        BlockPos targetPos = event.getFace() != null
                ? event.getPos().relative(event.getFace())
                : event.getPos();
        if (!canEmptyContainer(level, event.getEntity(), targetPos)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    public static boolean canEmptyContainer(ServerLevel level, Player player, BlockPos pos) {
        if (isExempt(player)) {
            return true;
        }
        PlacementCheck check = checkPlacement(level, pos);
        if (!check.blocked()) {
            return true;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            notifyViolation(serverPlayer, check.nearbyStation(), pos);
        }
        return false;
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            syncToPlayer(player);
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NOTIFY_COOLDOWNS.clearPlayer(player);
        }
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        NOTIFY_COOLDOWNS.clearServer(event.getServer());
    }

    private static void syncToPlayer(ServerPlayer player) {
        if (player.connection.hasChannel(BoundsSync.TYPE)) {
            PacketDistributor.sendToPlayer(player, currentSyncPacket());
        }
    }

    /**
     * 当配置文件在服务端热重载或游戏内配置界面保存时，自动在主线程向所有在线客户端推送最新边界设置。
     */
    public static void syncIfServerRunning() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && server.isRunning()) {
            server.execute(() -> syncToAll(server));
        }
    }

    private static void syncToAll(MinecraftServer server) {
        if (server == null || server.getPlayerList() == null) {
            return;
        }
        BoundsSync packet = currentSyncPacket();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.connection.hasChannel(BoundsSync.TYPE)) {
                PacketDistributor.sendToPlayer(player, packet);
            }
        }
    }

    private static BoundsSync currentSyncPacket() {
        var opt = TweaksConfig.options();
        return new BoundsSync(
                opt.stationBuildLimitEnabled(),
                opt.stationBuildRadius()
        );
    }

    private static void receiveBoundsSync(BoundsSync packet, IPayloadContext context) {
        context.enqueueWork(() -> clientSyncHandler.accept(packet));
    }

    private static void receiveBoundaryFlash(BoundaryFlash packet, IPayloadContext context) {
        context.enqueueWork(() -> clientFlashHandler.accept(packet));
    }

    /**
     * 挂载于 {@code /unboundtweaks station bounds ...} 的管理员指令子树。
     */
    public static LiteralArgumentBuilder<CommandSourceStack> commandNode() {
        return Commands.literal("bounds")
                .requires(ServerAccess::canConfigure)
                .executes(StationBuildGuard::describeConfig)
                .then(Commands.literal("enabled")
                        .executes(StationBuildGuard::describeConfig)
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(StationBuildGuard::updateEnabled)))
                .then(Commands.literal("radius")
                        .executes(StationBuildGuard::describeConfig)
                        .then(Commands.argument("radius", IntegerArgumentType.integer(
                                TweaksConfig.MIN_STATION_BUILD_RADIUS, TweaksConfig.MAX_STATION_BUILD_RADIUS))
                                .executes(StationBuildGuard::updateRadius)))
                .then(Commands.literal("exemptOp")
                        .executes(StationBuildGuard::describeConfig)
                        .then(Commands.argument("exempt", BoolArgumentType.bool())
                                .executes(StationBuildGuard::updateExemptOp)));
    }

    private static int describeConfig(CommandContext<CommandSourceStack> context) {
        var opt = TweaksConfig.options();
        Component enabledStr = stateComponent(opt.stationBuildLimitEnabled());
        Component exemptStr = stateComponent(opt.stationBuildLimitExemptOps());
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_bounds.command.current",
                enabledStr,
                opt.stationBuildRadius(),
                exemptStr
        ), false);
        return 1;
    }

    private static int updateEnabled(CommandContext<CommandSourceStack> context) {
        boolean enabled = BoolArgumentType.getBool(context, "enabled");
        TweaksConfig.setStationBuildLimitEnabled(enabled);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_bounds.command.enabled_updated", stateComponent(enabled)), true);
        return 1;
    }

    private static int updateRadius(CommandContext<CommandSourceStack> context) {
        int radius = IntegerArgumentType.getInteger(context, "radius");
        TweaksConfig.setStationBuildRadius(radius);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_bounds.command.radius_updated", radius), true);
        return 1;
    }

    private static int updateExemptOp(CommandContext<CommandSourceStack> context) {
        boolean exempt = BoolArgumentType.getBool(context, "exempt");
        TweaksConfig.setStationBuildLimitExemptOps(exempt);
        context.getSource().sendSuccess(() -> Component.translatable(
                "unboundtweaks.station_bounds.command.exempt_updated", stateComponent(exempt)), true);
        return 1;
    }

    private static Component stateComponent(boolean enabled) {
        return Component.translatable(enabled
                ? "unboundtweaks.ships.command.state_on"
                : "unboundtweaks.ships.command.state_off");
    }

    /** S2C：实时同步服务端空间站固定正方体建造边界配置。 */
    public record BoundsSync(
            boolean enabled,
            int radius
    ) implements CustomPacketPayload {
        public static final Type<BoundsSync> TYPE = new Type<>(UnboundTweaks.id("station_bounds_sync"));
        public static final StreamCodec<FriendlyByteBuf, BoundsSync> STREAM_CODEC =
                StreamCodec.ofMember(BoundsSync::write, BoundsSync::read);

        public BoundsSync {
            radius = Math.clamp(radius, TweaksConfig.MIN_STATION_BUILD_RADIUS, TweaksConfig.MAX_STATION_BUILD_RADIUS);
        }

        private static BoundsSync read(FriendlyByteBuf buf) {
            return new BoundsSync(
                    buf.readBoolean(),
                    buf.readVarInt()
            );
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(enabled);
            buf.writeVarInt(radius);
        }

        @Override
        public Type<BoundsSync> type() {
            return TYPE;
        }
    }

    /** S2C：玩家越界尝试放置方块被拦截时触发客户端短暂闪显红色结界。 */
    public record BoundaryFlash(
            String stationId,
            BlockPos deniedPos
    ) implements CustomPacketPayload {
        public static final Type<BoundaryFlash> TYPE = new Type<>(UnboundTweaks.id("station_bounds_flash"));
        public static final StreamCodec<FriendlyByteBuf, BoundaryFlash> STREAM_CODEC =
                StreamCodec.ofMember(BoundaryFlash::write, BoundaryFlash::read);

        public BoundaryFlash {
            stationId = stationId == null ? "" : (stationId.length() > 128 ? stationId.substring(0, 128) : stationId);
            deniedPos = deniedPos == null ? BlockPos.ZERO : deniedPos.immutable();
        }

        private static BoundaryFlash read(FriendlyByteBuf buf) {
            return new BoundaryFlash(buf.readUtf(128), buf.readBlockPos());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(stationId, 128);
            buf.writeBlockPos(deniedPos);
        }

        @Override
        public Type<BoundaryFlash> type() {
            return TYPE;
        }
    }
}
