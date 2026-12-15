package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.mixin.OwnBuilderInvoker;
import io.github.finkkk.unboundtweaks.mixin.OwnDismantleInvoker;
import io.github.finkkk.unboundtweaks.mixin.OwnLiftInvoker;
import io.github.finkkk.unboundtweaks.mixin.OwnStationsInvoker;
import io.github.finkkk.unboundtweaks.mixin.OwnSurveyInvoker;
import io.github.finkkk.unboundtweaks.mixin.ZeroGForgeInvoker;
import io.github.finkkk.unboundtweaks.space.UnboundSurveyBridge.PartEntry;
import io.github.finkkk.unboundtweaks.space.UnboundSurveyBridge.ScanHandle;
import io.github.finkkk.unboundtweaks.space.UnboundSurveyBridge.SurveyResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import me.moltea.unbound.mc.world.Players;
import me.moltea.unbound.network.EmitterCuePayload;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.platform.Services;
import me.moltea.unbound.registry.ModSounds;
import me.moltea.unbound.space.ShipEntity;
import me.moltea.unbound.space.ShipForm;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.autopilot.Autopilot;
import me.moltea.unbound.space.autopilot.Voyage;
import me.moltea.unbound.space.autopilot.Voyages;
import me.moltea.unbound.space.emitter.EmitterStructure;
import me.moltea.unbound.space.emitter.OrbitalHeartBlock;
import me.moltea.unbound.space.emitter.OrbitalHeartBlockEntity;
import me.moltea.unbound.space.freighter.FreighterMooring;
import me.moltea.unbound.space.research.Research;
import me.moltea.unbound.space.station.Station;
import me.moltea.unbound.space.station.Stations;
import me.moltea.unbound.space.station.own.HarbourSurvey;
import me.moltea.unbound.space.station.own.OwnBuilder;
import me.moltea.unbound.space.station.own.OwnDismantle;
import me.moltea.unbound.space.station.own.OwnHangar;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import me.moltea.unbound.util.Buckets;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OP 专用的空间站远程删除引擎。
 * <p>
 * 完整流程：
 * <ol>
 *   <li>使用带有限生命周期（60 tick 兜底自动过期）的区域区块票据短暂加载目标空间站所在太空区块与地面发射器区块，
 *       绝不写入永久强加载（{@code setChunkForced}）；</li>
 *   <li>等待目标区块加载就绪后，驱动 Unbound 原生 {@code OwnSurvey$Scan} 并完整执行与 {@code OwnDismantle} 一致的全部拆解前校验
 *       （施工中、拆解锁、缺失方块、玩家外来方块、容器/储罐残留、轨道船坞工作/库存、停靠/旁泊/自动航行飞船、生物实体、光束电梯乘员、零重力锻炉等）；</li>
 *   <li>若任一校验未通过，立即中止并释放全部临时区块票据，把全部阻碍原因原样汇报给 OP，不改动空间站任何方块或数据；</li>
 *   <li>若校验全部通过，执行 Unbound 原生整站拆解与疏散流程（{@code OwnStations.dissolve}），并持续维持区块加载直至
 *       {@code OwnBuilder} 彻底清空空间站所有残骸区块且地面轨道发射器解除绑定并熄灭后，才最终释放全部临时区块票据，杜绝僵尸空间站与服务器卡顿。</li>
 * </ol>
 */
public final class StationDeleter {
    private static final Logger LOGGER = LoggerFactory.getLogger(StationDeleter.class);
    /** 临时区域票据：60 tick 自动过期兜底，并在任务结束时主动 removeRegionTicket 立即释放。 */
    private static final TicketType<UUID> DELETE_TICKET = TicketType.create(
            "unboundtweaks_station_delete",
            Comparator.<UUID>naturalOrder(),
            60
    );
    private static final int TICKET_RADIUS = 1;
    private static final int TICKET_REFRESH_INTERVAL = 20;
    private static final int SCAN_TIMEOUT_TICKS = 400;
    private static final int CLEANUP_TIMEOUT_TICKS = 3600;
    private static final long FOREIGN_SWEEP_BUDGET_NANOS = 1_500_000L;

    private static final Map<MinecraftServer, Map<String, DeleteJob>> ACTIVE = new IdentityHashMap<>();

    private StationDeleter() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(StationDeleter::onServerTick);
        NeoForge.EVENT_BUS.addListener(StationDeleter::onServerStopped);
    }

    /** 远程删除模式：标准校验 / 忽略结构差异警告 / 到期无条件强删（无视全部阻碍）。 */
    public enum DeleteMode {
        STANDARD,
        FORCE_WARNINGS,
        UNCONDITIONAL
    }

    /** 判断指定空间站是否正处于本模组驱动的远程删除队列中。 */
    public static boolean isDeleting(MinecraftServer server, String stationId) {
        if (server == null || stationId == null || stationId.isEmpty()) {
            return false;
        }
        Map<String, DeleteJob> jobs = ACTIVE.get(server);
        return jobs != null && jobs.containsKey(stationId);
    }

    /** 返回当前全服正在异步执行远程删除的任务总数（用于限流并发自动清理）。 */
    public static int activeJobCount(MinecraftServer server) {
        if (server == null) {
            return 0;
        }
        Map<String, DeleteJob> jobs = ACTIVE.get(server);
        return jobs == null ? 0 : jobs.size();
    }

    /**
     * 发起一次远程空间站删除（默认遇到结构差异警告时先回报给 OP 二次确认）。
     */
    public static void requestDelete(MinecraftServer server, String rawStationId,
                                     ServerPlayer actor, String actorName, DeleteListener listener) {
        requestDelete(server, rawStationId, actor, actorName, DeleteMode.STANDARD, false, listener);
    }

    /**
     * 发起一次远程空间站删除（调用方必须已校验 OP / 控制台权限）。
     *
     * @param actor         发起删除的 OP 玩家；控制台执行时为 {@code null}
     * @param actorName     用于日志与站内成员通知的管理员名称
     * @param allowWarnings 为 {@code true} 时允许忽略仅属于警告级别的结构差异（缺失蓝图方块、玩家放置外来方块）并顺带清理外来方块
     * @param listener      异步结果回调（开始 / 仅警告待确认 / 硬性阻碍拦截 / 彻底删除 / 异常失败）
     */
    public static void requestDelete(MinecraftServer server, String rawStationId,
                                     ServerPlayer actor, String actorName,
                                     boolean allowWarnings, DeleteListener listener) {
        requestDelete(server, rawStationId, actor, actorName,
                allowWarnings ? DeleteMode.FORCE_WARNINGS : DeleteMode.STANDARD, false, listener);
    }

    /**
     * 发起指定模式的远程空间站删除（支持 {@link DeleteMode#UNCONDITIONAL} 到期自动无条件强删）。
     *
     * @param leaseExpired 为 {@code true} 时向站内在线成员发送“期限到期自动强制清除”的专属通知文案
     */
    public static void requestDelete(MinecraftServer server, String rawStationId,
                                     ServerPlayer actor, String actorName,
                                     DeleteMode mode, boolean leaseExpired, DeleteListener listener) {
        String stationId = rawStationId == null ? "" : rawStationId.trim();
        if (stationId.isEmpty()) {
            listener.onFailed(stationId, Component.translatable("unboundtweaks.station_delete.not_found", stationId));
            return;
        }
        OwnStations stations = OwnStations.of(server);
        OwnStation station = stations.get(stationId);
        if (station == null) {
            listener.onFailed(stationId, Component.translatable("unboundtweaks.station_delete.not_found", stationId));
            return;
        }

        Map<String, DeleteJob> jobs = ACTIVE.get(server);
        if (jobs != null && jobs.containsKey(stationId)) {
            listener.onFailed(stationId, Component.translatable(
                    "unboundtweaks.station_delete.already_running", station.displayName(), stationId));
            return;
        }

        // 标准/忽略警告模式先执行前置即时检验；无条件强删模式直接越过所有施工/拆解锁阻碍。
        if (mode != DeleteMode.UNCONDITIONAL) {
            List<Component> immediateBlocks = collectImmediateBlocks(station);
            if (!immediateBlocks.isEmpty()) {
                listener.onBlocked(stationId, station.displayName(), immediateBlocks);
                return;
            }
        }

        SpaceMap.Body body = SpaceMap.byId(station.body());
        ResourceKey<Level> spaceKey = body != null ? SpaceMap.spaceOf(body) : null;
        ServerLevel spaceLevel = spaceKey != null ? server.getLevel(spaceKey) : null;
        if (spaceLevel == null) {
            listener.onFailed(stationId, Component.translatable("unboundtweaks.station_delete.no_space_level", stationId));
            return;
        }

        Station stand = OwnSurveyInvoker.unboundtweaks$stand(station);
        ScanHandle scan = UnboundSurveyBridge.startWholeScan(spaceLevel, station);
        UUID actorId = actor != null ? actor.getUUID() : null;
        String resolvedActorName = (actorName == null || actorName.isBlank()) ? "Server" : actorName;

        DeleteJob job = new DeleteJob(
                stationId,
                station.displayName(),
                spaceKey,
                station.emitter().orElse(null),
                stand,
                scan,
                actorId,
                resolvedActorName,
                mode,
                leaseExpired,
                listener
        );
        job.addSpaceChunksAround(stand);
        job.addEmitterChunkIfPresent(server);
        try {
            job.refreshTickets(server);
        } catch (RuntimeException exception) {
            job.releaseTickets(server);
            throw exception;
        }
        ACTIVE.computeIfAbsent(server, key -> new LinkedHashMap<>()).put(stationId, job);

        listener.onStarted(stationId, station.displayName());
    }

    /**
     * 执行与 Unbound {@code OwnDismantle.report(..., "all", ...)} 等价的全部即时状态检查（不含背包空位限制）。
     */
    static List<Component> collectImmediateBlocks(OwnStation station) {
        List<Component> blocks = new ArrayList<>();
        String id = station.id();
        if (!station.built()
                || (OwnBuilder.building(id) && !OwnDismantle.locked(id))
                || (station.pending() != null && !station.pending().isEmpty())) {
            blocks.add(unboundText("building"));
        }
        if (OwnDismantle.locked(id)) {
            blocks.add(unboundText("locked"));
        }
        return blocks;
    }

    /**
     * 对已加载并扫描完成的空间站执行与 Unbound {@code OwnDismantle.report(..., "all", ...)} 一致的全部校验，
     * 并拆分为：
     * <ul>
     *   <li>{@code hardBlocks}：不可越过的安全阻碍（施工/拆解锁、飞船/航线/泊位、电梯乘员、站内自带容器/储罐残留、船坞状态、锻炉状态）；</li>
     *   <li>{@code warnings}：仅作警告、允许 OP 在弹窗二次确认后直接强制删除的项目（缺失蓝图方块、玩家放置的外来方块、站内生物与非原生实体）。</li>
     * </ul>
     */
    static ValidationReport collectFullValidation(MinecraftServer server, ServerLevel spaceLevel,
                                                  OwnStations stations, OwnStation station,
                                                  Station stand, BoundingBox box, SurveyResult survey) {
        List<Component> hardBlocks = new ArrayList<>(collectImmediateBlocks(station));
        List<Component> warnings = new ArrayList<>();
        long gameTime = spaceLevel.getGameTime();
        AABB region = OwnDismantleInvoker.unboundtweaks$region(stand, box, true);

        // 1. 停靠或旁泊的星舰 / 自动驾驶记录 / 机库船台飞船（对齐 OwnDismantle.ships）
        checkShipsAndBerths(server, spaceLevel, station, region, gameTime, hardBlocks);

        // 2. 空间站范围内的生物与其他非原生实体：归类为可确认忽略的警告，再次确认强制删除时直接清除，不阻断删除。
        checkCreatures(spaceLevel, station, region, warnings);

        // 3. 光束电梯中的乘员（对齐 OwnDismantle.report）
        List<Component> riders = OwnLiftInvoker.unboundtweaks$riders(server, station);
        if (riders != null && !riders.isEmpty()) {
            hardBlocks.add(unboundText("riders", formatComponentList(riders, 4)));
        }

        // 4. 结构蓝图比对结果：缺失方块与玩家放置外来方块归类为可确认忽略的警告；容器/储罐残留与船坞状态仍为硬性阻碍。
        if (!survey.missing().isEmpty()) {
            warnings.add(unboundText("missing", formatBlocks(survey.missing())));
        }
        if (!survey.foreign().isEmpty()) {
            int totalForeign = 0;
            for (int count : survey.foreign().values()) {
                totalForeign += count;
            }
            warnings.add(unboundText("foreign", totalForeign, formatBlocks(survey.foreign())));
        }
        survey.loads().forEach((block, counts) -> {
            if (counts != null && counts.length >= 3) {
                if (counts[1] > 0) {
                    hardBlocks.add(unboundText("load_items", block.getName(), counts[0], counts[1]));
                }
                if (counts[2] > 0) {
                    hardBlocks.add(unboundText("load_liquid", block.getName(), counts[0], Buckets.of(counts[2])));
                }
            }
        });
        if (survey.yardBusy()) {
            hardBlocks.add(unboundText("yard_busy"));
        }
        if (survey.yardStored() > 0) {
            hardBlocks.add(unboundText("yard_stored", survey.yardStored()));
        }

        // 5. 零重力锻炉加工中或存在未取出的成品（对齐 OwnDismantle.module("forge")）
        if (station.has("forge")) {
            CompoundTag works = stations.works(station.id());
            if (works != null && works.contains("forge_recipe")) {
                int[] values = ZeroGForgeInvoker.unboundtweaks$values(stations, station, gameTime);
                if (values != null && values.length > 1 && values[1] > 0) {
                    hardBlocks.add(unboundText("forging", values[1]));
                } else {
                    hardBlocks.add(unboundText("forged"));
                }
            }
        }

        return new ValidationReport(List.copyOf(hardBlocks), List.copyOf(warnings));
    }

    private static void checkShipsAndBerths(MinecraftServer server, ServerLevel spaceLevel, OwnStation station,
                                            AABB region, long gameTime, List<Component> blocks) {
        List<Component> shipLabels = new ArrayList<>();
        AABB shipBox = region.inflate(2.0);
        for (ShipEntity ship : spaceLevel.getEntitiesOfClass(ShipEntity.class, shipBox)) {
            shipLabels.add(formatShipName(ship));
        }

        Voyages voyages = Voyages.of(server);
        for (Voyages.Entry entry : voyages.all()) {
            if (entry.space().equals(spaceLevel.dimension()) && voyages.live(entry.ship()) == null) {
                Voyage voyage = Voyages.voyageOf(server, entry.ship());
                if (voyage != null && shipBox.contains(voyage.position(gameTime))) {
                    shipLabels.add(unboundText("ship_record"));
                }
            }
        }

        if (!shipLabels.isEmpty()) {
            blocks.add(unboundText("ships", shipLabels.size(), formatComponentList(shipLabels, 4)));
        }

        if (station.hangar() != null && !station.hangar().isEmpty()) {
            List<Component> berthLabels = new ArrayList<>(station.hangar().size());
            for (OwnStation.Berth berth : station.hangar()) {
                berthLabels.add(ShipForm.name(berth.form()));
            }
            blocks.add(unboundText("berths", berthLabels.size(), formatComponentList(berthLabels, 4)));
        }
    }

    private static void checkCreatures(ServerLevel spaceLevel, OwnStation station, AABB region, List<Component> blocks) {
        List<Component> creatureLabels = new ArrayList<>();
        List<Entity> entities = spaceLevel.getEntities(
                (Entity) null,
                region,
                entity -> !(entity instanceof Player) && !(entity instanceof ShipEntity)
        );
        for (Entity entity : entities) {
            if (entity instanceof ItemEntity
                    || entity instanceof ExperienceOrb
                    || entity instanceof Projectile
                    || entity instanceof Display) {
                continue;
            }
            if (entity instanceof Enemy && !entity.hasCustomName()) {
                continue;
            }
            if (OwnDismantleInvoker.unboundtweaks$ours(station, entity)) {
                continue;
            }
            creatureLabels.add(entity.getDisplayName());
        }
        if (!creatureLabels.isEmpty()) {
            blocks.add(unboundText("creatures", creatureLabels.size(), formatComponentList(creatureLabels, 5)));
        }
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        Map<String, DeleteJob> jobs = ACTIVE.get(server);
        if (jobs == null || jobs.isEmpty()) {
            return;
        }
        var batch = List.copyOf(jobs.values());
        int first = Math.floorMod(server.getTickCount(), batch.size());
        long sweepDeadline = System.nanoTime() + FOREIGN_SWEEP_BUDGET_NANOS;
        for (int i = 0; i < batch.size(); i++) {
            DeleteJob job = batch.get((first + i) % batch.size());
            boolean finished = false;
            try {
                finished = tickJob(server, job, sweepDeadline);
            } catch (RuntimeException e) {
                LOGGER.error("Remote deletion failed unexpectedly for station {}", job.stationId, e);
                finished = true;
                try {
                    job.listener.onFailed(job.stationId,
                            Component.translatable("unboundtweaks.station_delete.internal_error", job.stationId));
                } catch (RuntimeException callbackError) {
                    LOGGER.warn("Remote deletion failure callback also failed for station {}", job.stationId, callbackError);
                }
            }
            if (finished) {
                job.releaseTickets(server);
                jobs.remove(job.stationId, job);
            }
        }
        if (jobs.isEmpty()) {
            ACTIVE.remove(server);
        }
    }

    private static boolean tickJob(MinecraftServer server, DeleteJob job, long sweepDeadline) {
        // A queued lease scan can stop safely. Once dismantling starts, finish releasing the occupied area.
        if (job.leaseExpired && job.phase == JobPhase.LOADING_AND_SCANNING && !TweaksConfig.options().stationLeaseEnabled()) {
            return true;
        }
        job.ticksElapsed++;
        if (job.ticksElapsed % TICKET_REFRESH_INTERVAL == 0) {
            job.refreshTickets(server);
        }

        if (job.phase == JobPhase.LOADING_AND_SCANNING) {
            return tickLoadingAndScanning(server, job);
        }
        return tickWaitingCleanup(server, job, sweepDeadline);
    }

    private static boolean tickLoadingAndScanning(MinecraftServer server, DeleteJob job) {
        OwnStations stations = OwnStations.of(server);
        OwnStation station = stations.get(job.stationId);
        if (station == null) {
            job.listener.onFailed(job.stationId,
                    Component.translatable("unboundtweaks.station_delete.not_found", job.stationId));
            return true;
        }

        ServerLevel spaceLevel = server.getLevel(job.spaceKey);
        if (spaceLevel == null) {
            job.listener.onFailed(job.stationId,
                    Component.translatable("unboundtweaks.station_delete.no_space_level", job.stationId));
            return true;
        }

        // 若蓝图边界箱已计算完成，补齐可能超出初始半径的边界区块票据。
        BoundingBox box = job.scan.box();
        if (box != null && !job.boxTicketsAdded) {
            job.boxTicketsAdded = true;
            job.addSpaceChunksForBox(box);
            job.refreshTickets(server);
        }

        if (!job.areSpaceChunksLoaded(spaceLevel)) {
            if (job.ticksElapsed > SCAN_TIMEOUT_TICKS) {
                job.listener.onFailed(job.stationId, unboundText("not_seen"));
                return true;
            }
            return false;
        }

        boolean scanDone = job.scan.advance();
        if (!scanDone) {
            if (job.ticksElapsed > SCAN_TIMEOUT_TICKS) {
                job.listener.onFailed(job.stationId, unboundText("not_seen"));
                return true;
            }
            return false;
        }

        // 扫描完成后执行最终完整性与全部 Unbound 校验（UNCONDITIONAL 模式跳过一切阻碍，直接无条件强制拆除）。
        BoundingBox finalBox = job.scan.box();
        SurveyResult survey = job.scan.finalSnapshot();
        if (job.mode != DeleteMode.UNCONDITIONAL) {
            ValidationReport report = collectFullValidation(
                    server, spaceLevel, stations, station, job.stand, finalBox, survey);
            if (!report.hardBlocks().isEmpty()) {
                job.listener.onBlocked(job.stationId, station.displayName(), report.hardBlocks());
                return true;
            }
            if (!report.warnings().isEmpty() && job.mode != DeleteMode.FORCE_WARNINGS) {
                job.listener.onWarnings(job.stationId, station.displayName(), report.warnings());
                return true;
            }
        }

        if (job.leaseExpired) {
            // An administrator can extend the lease while this scan waits for chunks to load.
            var lease = StationLeaseData.of(server).get(job.stationId);
            if (!TweaksConfig.options().stationLeaseEnabled() || lease == null
                    || lease.expiresAtMillis() > System.currentTimeMillis()) {
                return true;
            }
        }

        // 无条件强删前安全释放在机库泊位内的虚拟停放星舰，避免空间站注销后星舰失去泊位归属。
        if (job.mode == DeleteMode.UNCONDITIONAL) {
            station = releaseHangarShipsSafely(spaceLevel, stations, station);
        }

        // 校验通过（或仅存在可忽略警告且 OP 已确认强制删除，或到期无条件强删）：执行整站拆解并登记残留方块清扫。
        job.finalBox = finalBox;
        job.finalRegion = OwnDismantleInvoker.unboundtweaks$region(job.stand, finalBox, true);
        boolean areaCleanup = TweaksConfig.options().stationPostDeleteAreaCleanup();
        job.cleanupForeignBlocks = !areaCleanup
                && finalBox != null
                && (job.mode == DeleteMode.UNCONDITIONAL || !survey.foreign().isEmpty());
        job.foreignBlocksCleared = !job.cleanupForeignBlocks;
        commitFullDismantle(server, spaceLevel, stations, station, job.stand, finalBox, job);

        // 若地面发射器区块已加载，立即解除发射器绑定并熄灭；否则在清理等待阶段继续加载直至完成。
        if (tryResetGroundEmitter(server, job)) {
            job.releaseEmitterTickets(server);
        }

        job.phase = JobPhase.WAITING_CLEANUP;
        job.cleanupStartTick = job.ticksElapsed;
        return false;
    }

    private static boolean tickWaitingCleanup(MinecraftServer server, DeleteJob job, long sweepDeadline) {
        OwnStations stations = OwnStations.of(server);
        if (stations.get(job.stationId) != null) {
            LOGGER.warn("Stopping cleanup because the station slot {} has been reused", job.stationId);
            job.listener.onFailed(job.stationId, Component.translatable("unboundtweaks.station_delete.slot_reused", job.stationId));
            return true;
        }
        if (!job.emitterCleaned && tryResetGroundEmitter(server, job)) {
            job.releaseEmitterTickets(server);
        }

        boolean spaceCleared = stations.ruin(job.stationId) == null && !OwnBuilder.building(job.stationId);
        if (spaceCleared && !job.foreignBlocksCleared) {
            sweepRemainingForeignBlocks(server, job, sweepDeadline);
        }
        if (spaceCleared && job.foreignBlocksCleared) {
            // Residue cleanup owns a separate batch of tickets. Release the full survey footprint now.
            job.releaseSpaceTickets(server);
        }
        boolean residueCleared = !StationResidueCleaner.isCleaning(server, job.stationId);

        if (spaceCleared && job.foreignBlocksCleared && residueCleared && job.emitterCleaned) {
            job.listener.onSucceeded(job.stationId, job.displayName);
            return true;
        }

        if (job.ticksElapsed - job.cleanupStartTick > CLEANUP_TIMEOUT_TICKS) {
            LOGGER.warn("Remote deletion cleanup timed out for station {} (spaceCleared={}, foreignCleared={}, residueCleared={}, emitterCleaned={})",
                    job.stationId, spaceCleared, job.foreignBlocksCleared, residueCleared, job.emitterCleaned);
            if (spaceCleared && job.foreignBlocksCleared && residueCleared) {
                // 太空本体与残留方块均已清完，仅地面发射器未能及时加载时，仍视为本体已删并提示发射器将在下次加载时自动复位。
                job.listener.onSucceeded(job.stationId, job.displayName);
            } else {
                job.listener.onFailed(job.stationId,
                        Component.translatable("unboundtweaks.station_delete.cleanup_timeout", job.displayName));
            }
            return true;
        }

        return false;
    }

    /**
     * 当全域清扫关闭时，补扫蓝图范围内的玩家方块。各任务共用时间预算，清扫可以从区段中间续跑。
     */
    private static void sweepRemainingForeignBlocks(MinecraftServer server, DeleteJob job, long deadline) {
        ServerLevel spaceLevel = server.getLevel(job.spaceKey);
        BoundingBox box = job.finalBox;
        if (spaceLevel == null || box == null) {
            job.foreignBlocksCleared = true;
            return;
        }
        if (StationSectionSweep.expired(deadline)) {
            return;
        }
        AABB envelope = AABB.of(box);
        AABB itemSweepArea = job.finalRegion != null ? job.finalRegion.inflate(2.0) : null;
        if (itemSweepArea != null) {
            envelope = envelope.minmax(itemSweepArea);
        }
        List<AABB> protectedStations = StationResidueCleaner.collectOtherStationBoxes(server, spaceLevel, job.stationId, envelope);

        int minCx = box.minX() >> 4;
        int maxCx = box.maxX() >> 4;
        int minSy = box.minY() >> 4;
        int maxSy = box.maxY() >> 4;
        int minCz = box.minZ() >> 4;
        int maxCz = box.maxZ() >> 4;

        int spanX = maxCx - minCx + 1;
        int spanZ = maxCz - minCz + 1;
        int spanY = maxSy - minSy + 1;
        int totalSections = spanX * spanZ * spanY;

        while (job.sweepSectionIndex < totalSections) {
            if (StationSectionSweep.expired(deadline)) {
                return;
            }
            int idx = job.sweepSectionIndex;
            int cx = minCx + (idx % spanX);
            int cz = minCz + ((idx / spanX) % spanZ);
            int sy = minSy + (idx / (spanX * spanZ));

            LevelChunk chunk = spaceLevel.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                return;
            }

            if (!job.sectionSweep.advance(chunk, sy, box, deadline,
                    (pos, state) -> removeForeignBlock(spaceLevel, job, protectedStations, pos, state))) {
                return;
            }
            job.sweepSectionIndex++;
        }

        // 清扫可能因模组方块自定义 onRemove 掉落出的零星物品实体，确保空间站旧址彻底干净。
        if (itemSweepArea != null) {
            List<ItemEntity> strayItems = spaceLevel.getEntitiesOfClass(ItemEntity.class, itemSweepArea,
                    item -> !StationResidueCleaner.isInsideAny(protectedStations, item.blockPosition()));
            for (ItemEntity item : strayItems) {
                item.discard();
            }
        }

        job.foreignBlocksCleared = true;
        LOGGER.info("Force-delete foreign block sweep cleared {} leftover blocks for station {}",
                job.sweptForeignBlocks, job.stationId);
    }

    private static void removeForeignBlock(ServerLevel level, DeleteJob job, List<AABB> protectedStations,
                                           BlockPos pos, BlockState state) {
        if (state.is(HarbourSurvey.NATURAL) || state.getBlock().defaultDestroyTime() < 0.0F
                || StationResidueCleaner.isInsideAny(protectedStations, pos)) {
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) {
            Clearable.tryClear(be);
            level.removeBlockEntity(pos);
        }
        if (level.setBlock(pos, Blocks.AIR.defaultBlockState(),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)) {
            job.sweptForeignBlocks++;
        }
    }

    /**
     * 对齐 {@code OwnDismantle.commit} 与 {@code OwnDismantle.all} 执行整站清理、人员疏散与残骸入队拆除。
     */
    private static void commitFullDismantle(MinecraftServer server, ServerLevel spaceLevel,
                                            OwnStations stations, OwnStation station,
                                            Station stand, BoundingBox scanBox, DeleteJob job) {
        AABB region = OwnDismantleInvoker.unboundtweaks$region(stand, scanBox, true);

        // 1. 关闭站上在线玩家打开的容器，避免容器界面持有即将销毁的方块实体引用。
        List<ServerPlayer> aboardPlayers = OwnDismantleInvoker.unboundtweaks$aboard(server, station, stand);
        for (ServerPlayer player : aboardPlayers) {
            if (player.containerMenu != player.inventoryMenu) {
                player.closeContainer();
            }
        }

        // 2. 结算已完成但尚未派发的研究进度（对齐 OwnDismantle.commit）。
        ServerPlayer ownerPlayer = server.getPlayerList().getPlayer(station.owner());
        Research.settle(stations, station, spaceLevel.getGameTime());
        if (ownerPlayer != null) {
            Research.deliver(ownerPlayer, stations, station);
        }

        // 3. 清除空间站自有实体（船员、无人机、泊位装饰等）、站内掉落物以及残留的非玩家/非星舰生物与实体（无掉落直接清除）。
        AABB buildArea = StationBuildGuard.computeAllowedBox(
                spaceLevel, station, TweaksConfig.options().stationBuildRadius());
        AABB entityArea = region.minmax(buildArea);
        List<Entity> cleanupEntities = spaceLevel.getEntities(
                (Entity) null,
                entityArea.inflate(64.0),
                entity -> !(entity instanceof Player)
                        && !(entity instanceof ShipEntity)
                        && (OwnDismantleInvoker.unboundtweaks$ours(station, entity)
                                || entityArea.contains(entity.position()))
        );
        for (Entity entity : cleanupEntities) {
            if (entity.isVehicle()) {
                entity.ejectPassengers();
            }
            entity.discard();
        }

        // 4. 清除重生点落在该空间站范围内的在线玩家床铺重生点。
        BoundingBox wholeBox = BoundingBox.fromCorners(
                BlockPos.containing(region.minX, region.minY, region.minZ),
                BlockPos.containing(region.maxX, region.maxY, region.maxZ)
        );
        OwnDismantleInvoker.unboundtweaks$bunks(server, station, stand, wholeBox);

        // 5. 通知正在自动驾驶飞往该空间站的在线玩家。
        for (ServerPlayer player : spaceLevel.players()) {
            if (player.getRootVehicle() instanceof ShipEntity ship) {
                Voyage voyage = Autopilot.voyage(ship);
                if (voyage != null && voyage.target != null && !voyage.target.isEmpty()) {
                    Station target = Stations.byMark(spaceLevel.dimension(), voyage.target);
                    if (target != null && station.id().equals(target.id())) {
                        Notice.send(player, Notice.Kind.WARN, unboundText("no_target", station.displayName()));
                    }
                }
            }
        }

        // 6. 播放空间站拆解音效并向附近观察者发送消散特效。
        Vec3 center = stand.center();
        double watchRange = stand.radius() + 900.0;
        double watchRangeSq = watchRange * watchRange;
        for (ServerPlayer watcher : spaceLevel.players()) {
            if (watcher.distanceToSqr(center) < watchRangeSq) {
                Services.NETWORK.sendToPlayer(watcher, new EmitterCuePayload(
                        EmitterCuePayload.FADE,
                        BlockPos.containing(center),
                        station.body(),
                        station.slot(),
                        watcher.level().getGameTime(),
                        new Vec3(stand.radius(), stand.height(), 0.0)
                ));
            }
        }
        spaceLevel.playSound(
                null,
                BlockPos.containing(center),
                ModSounds.of("act.station.dismantle"),
                SoundSource.BLOCKS,
                4.0F,
                0.7F
        );

        // 7. 逆序构造全部部件的 undo 任务列表，确保模块、层级、核心按原生顺序干净拆完。
        List<PartEntry> parts = UnboundSurveyBridge.parts(station);
        List<String> undoParts = new ArrayList<>(parts.size());
        for (int i = parts.size() - 1; i >= 0; i--) {
            PartEntry part = parts.get(i);
            undoParts.add(OwnBuilderInvoker.unboundtweaks$undo(part.name(), part.module()));
        }

        // 8. 登记离线休眠玩家与待疏散玩家的去向，随后立即疏散站上所有在线玩家。
        GlobalPos refuge = OwnDismantleInvoker.unboundtweaks$refuge(station);
        GlobalPos fallbackRefuge = refuge;
        if (fallbackRefuge == null) {
            ServerLevel respawnLevel = Players.respawnLevel(server);
            fallbackRefuge = GlobalPos.of(respawnLevel.dimension(), Players.worldSpawn(respawnLevel));
        }
        OwnStationsInvoker stationsInvoker = (OwnStationsInvoker) (Object) stations;
        stationsInvoker.unboundtweaks$shelter(server, station.id(), pos -> true, fallbackRefuge);
        stationsInvoker.unboundtweaks$reroute(
                pos -> pos.dimension().equals(stand.space())
                        && Vec3.atCenterOf(pos.pos()).distanceTo(center) < stand.radius() + 8.0,
                fallbackRefuge
        );

        Component actorLabel = Component.literal(job.actorName);
        Component memberNotice = job.leaseExpired
                ? Component.translatable("unboundtweaks.station_lease.expired_deleted_notice",
                        station.displayName(), station.id())
                : unboundText("told_all", actorLabel, station.displayName());
        Notice.Kind noticeKind = job.leaseExpired ? Notice.Kind.DENY : Notice.Kind.WARN;
        for (ServerPlayer aboard : aboardPlayers) {
            OwnLiftInvoker.unboundtweaks$forget(aboard);
            OwnDismantleInvoker.unboundtweaks$shelter(aboard, refuge);
            if (job.actorId == null || !job.actorId.equals(aboard.getUUID())) {
                Notice.send(aboard, noticeKind, memberNotice);
            }
        }

        // 9. 通知在线站主与团队成员空间站已被拆解。
        if (ownerPlayer != null && (job.actorId == null || !job.actorId.equals(ownerPlayer.getUUID()))) {
            Notice.send(ownerPlayer, noticeKind, memberNotice);
        }
        if (station.team() != null) {
            for (OwnStation.Mate mate : station.team()) {
                ServerPlayer matePlayer = server.getPlayerList().getPlayer(mate.id());
                if (matePlayer != null && (job.actorId == null || !job.actorId.equals(matePlayer.getUUID()))) {
                    Notice.send(matePlayer, noticeKind, memberNotice);
                }
            }
        }

        // 10. 先解除 0.18.2 新增的货船系泊（与官方整站拆解一致），再移出 OwnStations.byId、
        //     同步全服客户端并入队 OwnBuilder.undo 拆除全部结构方块。
        FreighterMooring.undockStation(server, station.id());
        stationsInvoker.unboundtweaks$dissolve(station, undoParts);
        // 合并蓝图扫描边界箱进全域防遗留清扫任务（若配置开启），确保扩容层、外环、顶层甲板与外来方块零残留。
        StationResidueCleaner.scheduleAfterDissolve(server, station, scanBox);
        StationLeaseData.of(server).remove(station.id());
        LOGGER.info("{} initiated full remote dissolve of station {} (mode={}, {} undo parts)",
                job.actorName, station.id(), job.mode, undoParts.size());
    }

    /**
     * 到期无条件强删前，将停泊在空间站虚拟机库中的星舰安全释放到开放太空，避免删除空间站后星舰变成孤立记录。
     */
    private static OwnStation releaseHangarShipsSafely(ServerLevel spaceLevel, OwnStations stations, OwnStation station) {
        if (station.hangar() == null || station.hangar().isEmpty()) {
            return station;
        }
        List<OwnStation.Berth> berths = List.copyOf(station.hangar());
        OwnStation current = station;
        for (OwnStation.Berth berth : berths) {
            try {
                OwnHangar.unpark(spaceLevel, stations, current, berth.ship());
                OwnStation refreshed = stations.get(station.id());
                if (refreshed != null) {
                    current = refreshed;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Could not unpark berthed ship {} while force-deleting station {}",
                        berth.ship(), station.id(), e);
            }
        }
        return current;
    }

    /**
     * 在地面发射器区块加载后立即解绑并熄灭对应的 {@link OrbitalHeartBlockEntity}，避免残留“僵尸光柱”。
     */
    private static boolean tryResetGroundEmitter(MinecraftServer server, DeleteJob job) {
        if (job.emitterCleaned) {
            return true;
        }
        if (job.emitterPos == null) {
            job.emitterCleaned = true;
            return true;
        }
        ServerLevel emitterLevel = server.getLevel(job.emitterPos.dimension());
        if (emitterLevel == null) {
            job.emitterCleaned = true;
            return true;
        }
        BlockPos pos = job.emitterPos.pos();
        ChunkPos chunkPos = new ChunkPos(pos);
        if (emitterLevel.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z) == null) {
            return false;
        }
        if (emitterLevel.getBlockEntity(pos) instanceof OrbitalHeartBlockEntity heart
                && job.stationId.equals(heart.station())) {
            BlockState state = emitterLevel.getBlockState(pos);
            heart.link("");
            boolean intact = EmitterStructure.missing(emitterLevel, pos).isEmpty();
            EmitterStructure.light(emitterLevel, pos, intact, false);
            if (state.hasProperty(OrbitalHeartBlock.STAGE)) {
                OrbitalHeartBlock.Stage nextStage = intact
                        ? OrbitalHeartBlock.Stage.READY
                        : OrbitalHeartBlock.Stage.IDLE;
                if (state.getValue(OrbitalHeartBlock.STAGE) != nextStage) {
                    emitterLevel.setBlock(pos, state.setValue(OrbitalHeartBlock.STAGE, nextStage), 3);
                }
            }
            emitterLevel.playSound(null, pos, ModSounds.of("emitter.stop"), SoundSource.BLOCKS, 1.0F, 0.6F);
        }
        job.emitterCleaned = true;
        return true;
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        Map<String, DeleteJob> jobs = ACTIVE.remove(server);
        if (jobs == null) {
            return;
        }
        for (DeleteJob job : jobs.values()) {
            job.releaseTickets(server);
        }
    }

    private static Component unboundText(String suffix, Object... args) {
        return Component.translatable("station.unbound.own.dismantle." + suffix, args);
    }

    private static Component formatComponentList(List<Component> items, int limit) {
        MutableComponent out = Component.empty();
        int shown = Math.min(limit, items.size());
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(items.get(i));
        }
        if (items.size() > limit) {
            out.append(", ").append(unboundText("more", items.size() - limit));
        }
        return out;
    }

    private static Component formatBlocks(Map<Block, Integer> counts) {
        List<Component> entries = new ArrayList<>(counts.size());
        counts.forEach((block, count) -> entries.add(
                Component.empty().append(block.getName()).append(" ×" + count)));
        return formatComponentList(entries, 4);
    }

    private static Component formatShipName(ShipEntity ship) {
        MutableComponent name = ShipForm.name(ship.base().id()).copy();
        List<Component> passengers = new ArrayList<>();
        for (Entity passenger : ship.getPassengers()) {
            if (passenger instanceof Player player) {
                passengers.add(player.getDisplayName());
            }
        }
        if (!passengers.isEmpty()) {
            name.append(" (").append(formatComponentList(passengers, 3)).append(")");
        }
        return name;
    }

    record ValidationReport(List<Component> hardBlocks, List<Component> warnings) {}

    public interface DeleteListener {
        void onStarted(String stationId, Component stationName);

        void onWarnings(String stationId, Component stationName, List<Component> warnings);

        void onBlocked(String stationId, Component stationName, List<Component> reasons);

        void onSucceeded(String stationId, Component stationName);

        void onFailed(String stationId, Component reason);
    }

    private enum JobPhase {
        LOADING_AND_SCANNING,
        WAITING_CLEANUP
    }

    private static final class DeleteJob {
        final UUID ticketOwner = UUID.randomUUID();
        final UUID emitterTicketOwner = UUID.randomUUID();
        final String stationId;
        final Component displayName;
        final ResourceKey<Level> spaceKey;
        final GlobalPos emitterPos;
        final Station stand;
        final ScanHandle scan;
        final UUID actorId;
        final String actorName;
        final DeleteMode mode;
        final boolean leaseExpired;
        final DeleteListener listener;

        final Set<ChunkPos> spaceChunks = new LinkedHashSet<>();
        final Set<ChunkPos> emitterChunks = new LinkedHashSet<>();
        final StationSectionSweep sectionSweep = new StationSectionSweep();
        JobPhase phase = JobPhase.LOADING_AND_SCANNING;
        boolean boxTicketsAdded;
        boolean emitterCleaned;
        BoundingBox finalBox;
        AABB finalRegion;
        boolean cleanupForeignBlocks;
        boolean foreignBlocksCleared = true;
        int sweepSectionIndex;
        int sweptForeignBlocks;
        int ticksElapsed;
        int cleanupStartTick;

        DeleteJob(String stationId, Component displayName, ResourceKey<Level> spaceKey,
                  GlobalPos emitterPos, Station stand, ScanHandle scan,
                  UUID actorId, String actorName, DeleteMode mode, boolean leaseExpired, DeleteListener listener) {
            this.stationId = stationId;
            this.displayName = displayName;
            this.spaceKey = spaceKey;
            this.emitterPos = emitterPos;
            this.stand = stand;
            this.scan = scan;
            this.actorId = actorId;
            this.actorName = actorName;
            this.mode = mode;
            this.leaseExpired = leaseExpired;
            this.listener = listener;
            this.emitterCleaned = emitterPos == null;
        }

        void addSpaceChunksAround(Station station) {
            int pad = (int) Math.ceil(station.radius()) + 12;
            int minCx = Mth.floor(station.center().x - pad) >> 4;
            int maxCx = Mth.floor(station.center().x + pad) >> 4;
            int minCz = Mth.floor(station.center().z - pad) >> 4;
            int maxCz = Mth.floor(station.center().z + pad) >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    spaceChunks.add(new ChunkPos(cx, cz));
                }
            }
        }

        void addSpaceChunksForBox(BoundingBox box) {
            int minCx = (box.minX() - 4) >> 4;
            int maxCx = (box.maxX() + 4) >> 4;
            int minCz = (box.minZ() - 4) >> 4;
            int maxCz = (box.maxZ() + 4) >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    spaceChunks.add(new ChunkPos(cx, cz));
                }
            }
        }

        void addEmitterChunkIfPresent(MinecraftServer server) {
            if (emitterPos == null) {
                return;
            }
            if (server.getLevel(emitterPos.dimension()) != null) {
                emitterChunks.add(new ChunkPos(emitterPos.pos()));
            }
        }

        boolean areSpaceChunksLoaded(ServerLevel spaceLevel) {
            for (ChunkPos pos : spaceChunks) {
                if (spaceLevel.getChunkSource().getChunkNow(pos.x, pos.z) == null) {
                    return false;
                }
            }
            return true;
        }

        void refreshTickets(MinecraftServer server) {
            ServerLevel spaceLevel = server.getLevel(spaceKey);
            if (spaceLevel != null && !spaceChunks.isEmpty()) {
                for (ChunkPos pos : spaceChunks) {
                    spaceLevel.getChunkSource().addRegionTicket(DELETE_TICKET, pos, TICKET_RADIUS, ticketOwner);
                }
                spaceLevel.resetEmptyTime();
            }
            if (emitterPos != null && !emitterCleaned && !emitterChunks.isEmpty()) {
                ServerLevel emitterLevel = server.getLevel(emitterPos.dimension());
                if (emitterLevel != null) {
                    for (ChunkPos pos : emitterChunks) {
                        emitterLevel.getChunkSource().addRegionTicket(DELETE_TICKET, pos, TICKET_RADIUS, emitterTicketOwner);
                    }
                    emitterLevel.resetEmptyTime();
                }
            }
        }

        void releaseEmitterTickets(MinecraftServer server) {
            if (emitterPos == null || emitterChunks.isEmpty()) {
                return;
            }
            ServerLevel emitterLevel = server.getLevel(emitterPos.dimension());
            if (emitterLevel != null) {
                for (ChunkPos pos : emitterChunks) {
                    emitterLevel.getChunkSource().removeRegionTicket(DELETE_TICKET, pos, TICKET_RADIUS, emitterTicketOwner);
                }
            }
            emitterChunks.clear();
        }

        void releaseTickets(MinecraftServer server) {
            releaseSpaceTickets(server);
            releaseEmitterTickets(server);
        }

        void releaseSpaceTickets(MinecraftServer server) {
            if (spaceChunks.isEmpty()) {
                return;
            }
            ServerLevel spaceLevel = server.getLevel(spaceKey);
            if (spaceLevel != null) {
                for (ChunkPos pos : spaceChunks) {
                    spaceLevel.getChunkSource().removeRegionTicket(DELETE_TICKET, pos, TICKET_RADIUS, ticketOwner);
                }
            }
            spaceChunks.clear();
        }
    }
}
