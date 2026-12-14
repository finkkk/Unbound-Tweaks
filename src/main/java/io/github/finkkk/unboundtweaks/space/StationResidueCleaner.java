package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.station.own.HarbourSurvey;
import me.moltea.unbound.space.station.own.OwnBuilder;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import me.moltea.unbound.space.yard.ShipyardPartBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.Clearable;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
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
 * 空间站拆解后防遗留全域清扫引擎。
 * <p>
 * 无论通过 Unbound 原生拆解（{@code OwnDismantle.all}）还是本模组远程删除/到期强删（{@link StationDeleter}），
 * 只要触发了整站销毁（{@code OwnStations.dissolve}），本清扫器就会在 Unbound 原生 {@code OwnBuilder.undo} 结束后，
 * 自动对空间站整个可建造范围（并集 Unbound 满级 3 层扩容 + 外环 + 顶层甲板包络）执行分批区块加载与时间片预算清扫：
 * <ul>
 *   <li>彻底清除任何残留的空间站不可破坏结构方块（扩容层、外环、甲板框架、模块接口、电梯井等）与玩家放置的残留方块；</li>
 *   <li>保留 {@link HarbourSurvey#NATURAL} 自然浮空岛方块，且绝不触碰任何其他存活空间站；</li>
 *   <li>清扫期间锁定对应轨道槽位（通过 {@code OwnStations.taken}），防止在彻底扫净前重建同槽位空间站导致叠层；</li>
 *   <li>区块分批加载。所有清扫任务共用每 tick 的方块处理时间，并轮换优先顺序。</li>
 * </ul>
 */
public final class StationResidueCleaner {
    private static final Logger LOGGER = LoggerFactory.getLogger(StationResidueCleaner.class);

    /** 有限期临时区块票据（80 tick 兜底自动过期，单区块清扫并静置完成后自动 removeRegionTicket）。 */
    private static final TicketType<UUID> CLEANUP_TICKET = TicketType.create(
            "unboundtweaks_station_residue_cleanup",
            Comparator.<UUID>naturalOrder(),
            80
    );
    /** 半径 2 可将目标区块提升至 level 31（ENTITY_TICKING）且 8 邻区块达 BLOCK_TICKING，避免边界区块与 C2ME 异步卸载竞态。 */
    private static final int TICKET_RADIUS = 2;
    private static final int TICKET_REFRESH_INTERVAL = 20;
    /** 单次同时保持加载的区块批次上限，即使管理员把建造半径调得很大也不会一次性拉满内存。 */
    private static final int CHUNK_BATCH_SIZE = 25;
    private static final long SWEEP_BUDGET_NANOS = 2_000_000L;
    private static final int UNDO_WAIT_TIMEOUT_TICKS = 2400;
    /** Unbound OwnBuilder 拆解结束后的额外静置 tick，避免与原版拆解尾帧竞态。 */
    private static final int UNDO_SETTLE_TICKS = 10;
    /** 第一轮全清结束后、进入复核扫尾前的静置 tick。 */
    private static final int VERIFY_SETTLE_TICKS = 10;
    /** 修改过方块的区块在移除票据前的最短保持 tick，确保 C2ME / 原版安全落盘。 */
    private static final int MODIFIED_TICKET_HOLD_TICKS = 20;
    private static final int CHUNK_WAIT_TIMEOUT_TICKS = 600;
    /** 覆盖 Unbound 满级空间站（core + tier_1..3 + ring + deck_3 + 模块）的最小兜底水平/纵向包络。 */
    private static final int MIN_ENVELOPE_HORIZONTAL = 65;
    private static final int MIN_ENVELOPE_UP = 65;
    private static final int MIN_ENVELOPE_DOWN = 80;

    private static final Map<MinecraftServer, Map<String, CleanupJob>> ACTIVE = new IdentityHashMap<>();
    /** 快速无锁判断任意空间站 ID 是否正处于清扫锁定期（供 OwnStations.taken 拦截同槽位抢建）。 */
    private static final Set<String> CLEANING_IDS = ConcurrentHashMap.newKeySet();

    private StationResidueCleaner() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(StationResidueCleaner::onServerTick);
        NeoForge.EVENT_BUS.addListener(StationResidueCleaner::onServerStopped);
    }

    /** 判断指定空间站 ID 当前是否正在等待或执行拆解后全域清扫。 */
    public static boolean isCleaning(String stationId) {
        return stationId != null && !stationId.isEmpty() && CLEANING_IDS.contains(stationId);
    }

    /** 判断指定服务器上的指定空间站 ID 是否处于清扫队列中。 */
    public static boolean isCleaning(MinecraftServer server, String stationId) {
        if (server == null || stationId == null || stationId.isEmpty()) {
            return false;
        }
        Map<String, CleanupJob> jobs = ACTIVE.get(server);
        return jobs != null && jobs.containsKey(stationId);
    }

    /**
     * 计算整站拆解后需要彻底清扫的方块边界箱（闭区间）。
     * <p>
     * 取以下两者的并集（再与可选 {@code extraBox} 并集）：
     * <ol>
     *   <li>空间站配置的可建造正方体范围（向下至少按满级 3 层扩容延展，确保能一并清掉此前可能已残留的低层扩容）；</li>
     *   <li>Unbound 原生满级结构兜底包络（水平 ±64、向上 +64、向下 -80）。</li>
     * </ol>
     */
    public static BoundingBox computeSweepBox(ServerLevel spaceLevel, Vec3 center, BoundingBox extraBox) {
        var opt = TweaksConfig.options();
        int radius = Math.max(MIN_ENVELOPE_HORIZONTAL, opt.stationBuildRadius());

        int cx = Mth.floor(center.x);
        int cy = Mth.floor(center.y);
        int cz = Mth.floor(center.z);

        int minX = cx - radius;
        int maxX = cx + radius;
        int minZ = cz - radius;
        int maxZ = cz + radius;
        int minY = Math.min(cy - MIN_ENVELOPE_DOWN, cy - radius);
        int maxY = Math.max(cy + MIN_ENVELOPE_UP, cy + radius);

        if (extraBox != null) {
            minX = Math.min(minX, extraBox.minX() - 2);
            maxX = Math.max(maxX, extraBox.maxX() + 2);
            minY = Math.min(minY, extraBox.minY() - 2);
            maxY = Math.max(maxY, extraBox.maxY() + 2);
            minZ = Math.min(minZ, extraBox.minZ() - 2);
            maxZ = Math.max(maxZ, extraBox.maxZ() + 2);
        }

        if (spaceLevel != null) {
            minY = Math.max(spaceLevel.getMinBuildHeight(), minY);
            maxY = Math.min(spaceLevel.getMaxBuildHeight() - 1, maxY);
        }
        if (minY > maxY) {
            minY = maxY;
        }
        return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * 在 {@code OwnStations.dissolve} 之后自动排入一次拆解后全域清扫任务（同时覆盖官方拆解与本模组远程删除）。
     */
    public static void scheduleAfterDissolve(MinecraftServer server, OwnStation station, BoundingBox extraBox) {
        if (server == null || station == null || !TweaksConfig.options().stationPostDeleteAreaCleanup()) {
            return;
        }
        SpaceMap.Body body = SpaceMap.byId(station.body());
        if (body == null) {
            return;
        }
        ResourceKey<Level> spaceKey = SpaceMap.spaceOf(body);
        ServerLevel spaceLevel = spaceKey != null ? server.getLevel(spaceKey) : null;
        if (spaceLevel == null) {
            return;
        }

        BoundingBox box = computeSweepBox(spaceLevel, station.center(), extraBox);
        Map<String, CleanupJob> jobs = ACTIVE.computeIfAbsent(server, key -> new LinkedHashMap<>());
        CleanupJob existing = jobs.get(station.id());
        if (existing != null) {
            // 若 StationDeleter 或 dissolve 已登记，则合并扩充边界箱，避免重复清扫。
            existing.expandBox(box);
            return;
        }

        CleanupJob job = new CleanupJob(station.id(), spaceKey, box, true, null);
        jobs.put(station.id(), job);
        CLEANING_IDS.add(station.id());
        LOGGER.info("Scheduled post-dismantle residue sweep for station {} in box [({}, {}, {}) -> ({}, {}, {})] ({} chunks)",
                station.id(), box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ(), job.allChunks.size());
    }

    /**
     * 供 OP 手动清理指定星球轨道槽位上的历史遗留残骸（仅在目标槽位当前没有存活空间站与拆解中残骸时允许执行）。
     *
     * @return 若成功排入返回 {@code null}；否则返回错误原因键或提示文本的枚举结果
     */
    public static ManualCleanupResult scheduleManualSlotCleanup(MinecraftServer server, SpaceMap.Body body, int slot,
                                                                Consumer<Integer> onCompleted) {
        if (server == null || body == null || slot < 0) {
            return ManualCleanupResult.INVALID_TARGET;
        }
        String stationId = OwnStation.id(body.id(), slot);
        OwnStations stations = OwnStations.of(server);
        if (stations.get(stationId) != null) {
            return ManualCleanupResult.OCCUPIED_BY_LIVE_STATION;
        }
        if (stations.ruin(stationId) != null || OwnBuilder.building(stationId)) {
            return ManualCleanupResult.STILL_DISMANTLING;
        }
        if (isCleaning(server, stationId)) {
            return ManualCleanupResult.ALREADY_CLEANING;
        }

        ResourceKey<Level> spaceKey = SpaceMap.spaceOf(body);
        ServerLevel spaceLevel = spaceKey != null ? server.getLevel(spaceKey) : null;
        if (spaceLevel == null) {
            return ManualCleanupResult.NO_SPACE_LEVEL;
        }

        Vec3 center = OwnStations.slotCenter(body, slot);
        BoundingBox box = computeSweepBox(spaceLevel, center, null);
        CleanupJob job = new CleanupJob(stationId, spaceKey, box, false, onCompleted);
        ACTIVE.computeIfAbsent(server, key -> new LinkedHashMap<>()).put(stationId, job);
        CLEANING_IDS.add(stationId);
        LOGGER.info("Scheduled manual OP residue cleanup for slot {} in box [({}, {}, {}) -> ({}, {}, {})] ({} chunks)",
                stationId, box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ(), job.allChunks.size());
        return ManualCleanupResult.STARTED;
    }

    public enum ManualCleanupResult {
        STARTED,
        INVALID_TARGET,
        OCCUPIED_BY_LIVE_STATION,
        STILL_DISMANTLING,
        ALREADY_CLEANING,
        NO_SPACE_LEVEL
    }

    private static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        Map<String, CleanupJob> jobs = ACTIVE.get(server);
        if (jobs == null || jobs.isEmpty()) {
            return;
        }
        var batch = List.copyOf(jobs.values());
        int first = Math.floorMod(server.getTickCount(), batch.size());
        long deadline = System.nanoTime() + SWEEP_BUDGET_NANOS;
        for (int i = 0; i < batch.size(); i++) {
            CleanupJob job = batch.get((first + i) % batch.size());
            boolean finished;
            try {
                finished = tickJob(server, job, deadline);
            } catch (RuntimeException e) {
                LOGGER.error("Station residue cleanup failed unexpectedly for {}", job.stationId, e);
                finished = true;
            }
            if (finished) {
                job.releaseActiveTickets(server);
                jobs.remove(job.stationId);
                CLEANING_IDS.remove(job.stationId);
                if (job.onCompleted != null) {
                    try {
                        job.onCompleted.accept(job.clearedBlocks);
                    } catch (RuntimeException e) {
                        LOGGER.warn("Manual cleanup completion callback failed for {}", job.stationId, e);
                    }
                }
            }
        }
        if (jobs.isEmpty()) {
            ACTIVE.remove(server);
        }
    }

    private static boolean tickJob(MinecraftServer server, CleanupJob job, long deadline) {
        job.ticksElapsed++;
        OwnStations stations = OwnStations.of(server);
        // 安全护栏：若同 ID 已出现新的存活空间站，立即中止清扫，绝不误删新站方块。
        if (stations.get(job.stationId) != null) {
            LOGGER.warn("Aborting residue cleanup for {} because a live station now exists at this slot", job.stationId);
            return true;
        }

        if (job.phase == Phase.WAITING_UNDO) {
            boolean undoDone = stations.ruin(job.stationId) == null && !OwnBuilder.building(job.stationId);
            if (!undoDone) {
                job.undoDoneTicks = 0;
                if (job.ticksElapsed > UNDO_WAIT_TIMEOUT_TICKS) {
                    LOGGER.warn("Timed out waiting for Unbound OwnBuilder undo on {}, proceeding to residue sweep anyway",
                            job.stationId);
                } else {
                    return false;
                }
            } else if (++job.undoDoneTicks < UNDO_SETTLE_TICKS) {
                return false;
            }
            job.phase = Phase.SWEEPING;
        }

        ServerLevel spaceLevel = server.getLevel(job.spaceKey);
        if (spaceLevel == null) {
            return true;
        }

        // 先释放已过静置期的修改区块票据，并在每 20 tick 续一次活跃票据。
        job.releaseExpiredHeldTickets(spaceLevel);
        if (!job.activeTickets.isEmpty() && job.ticksElapsed % TICKET_REFRESH_INTERVAL == 0) {
            job.refreshActiveTickets(spaceLevel);
        }

        if (job.phase == Phase.WAITING_VERIFY) {
            if (job.ticksElapsed - job.verifyWaitStartTick < VERIFY_SETTLE_TICKS) {
                return false;
            }
            job.phase = Phase.VERIFYING;
            job.chunkCursor = 0;
            job.sectionCursor = 0;
            job.sectionSweep.reset();
            job.batchWaitStartTick = job.ticksElapsed;
        }

        if (job.phase == Phase.FINAL_SETTLE) {
            return job.heldUntilTick.isEmpty();
        }

        // 确保当前批次的临时区块票据已挂上。
        if (job.activeTickets.isEmpty() && job.chunkCursor < job.allChunks.size()) {
            job.acquireNextBatch(spaceLevel);
            job.batchWaitStartTick = job.ticksElapsed;
        }

        if (StationSectionSweep.expired(deadline)) {
            return false;
        }
        var sweepArea = AABB.of(job.box);
        List<AABB> protectedOtherStations = collectOtherStationBoxes(server, spaceLevel, job.stationId, sweepArea);
        boolean verifying = job.phase == Phase.VERIFYING;

        while (job.chunkCursor < job.allChunks.size()) {
            ChunkPos cp = job.allChunks.get(job.chunkCursor);
            if (!job.activeTickets.contains(cp)) {
                job.acquireNextBatch(spaceLevel);
                job.batchWaitStartTick = job.ticksElapsed;
            }
            LevelChunk chunk = spaceLevel.getChunkSource().getChunkNow(cp.x, cp.z);
            if (chunk == null) {
                if (job.ticksElapsed - job.batchWaitStartTick > CHUNK_WAIT_TIMEOUT_TICKS) {
                    LOGGER.warn("Chunk ({}, {}) failed to load in time during residue {} for {}, skipping chunk",
                            cp.x, cp.z, verifying ? "verify" : "sweep", job.stationId);
                    job.releaseOrHoldChunkTicket(spaceLevel, cp, false);
                    job.chunkCursor++;
                    job.sectionCursor = 0;
                    job.sectionSweep.reset();
                    job.currentChunkModified = false;
                    job.batchWaitStartTick = job.ticksElapsed;
                    continue;
                }
                return false;
            }

            boolean chunkFinished = sweepChunk(spaceLevel, chunk, job, protectedOtherStations, deadline, verifying);
            if (!chunkFinished) {
                return false;
            }
            if (job.currentChunkModified) {
                chunk.setUnsaved(true);
                SpaceChunkSaveFix.markCleared(spaceLevel, cp);
                job.modifiedChunks.add(cp);
            }
            job.releaseOrHoldChunkTicket(spaceLevel, cp, job.currentChunkModified);
            job.chunkCursor++;
            job.sectionCursor = 0;
            job.currentChunkModified = false;
            job.batchWaitStartTick = job.ticksElapsed;

            if (StationSectionSweep.expired(deadline)) {
                return false;
            }
        }

        if (!verifying) {
            job.phase = Phase.WAITING_VERIFY;
            job.verifyWaitStartTick = job.ticksElapsed;
            return false;
        }

        // 清扫与复核全部完成后，清理区域内可能残留的掉落物与展示实体（不触碰玩家与星舰）。
        List<Entity> stray = spaceLevel.getEntities(
                (Entity) null,
                sweepArea,
                entity -> (entity instanceof ItemEntity || entity instanceof Display)
                        && !isInsideAny(protectedOtherStations, entity.blockPosition())
        );
        for (Entity entity : stray) {
            entity.discard();
        }

        if (job.verifyClearedBlocks > 0) {
            LOGGER.warn("Post-dismantle verify pass for {} caught and cleared {} extra stubborn block(s)",
                    job.stationId, job.verifyClearedBlocks);
        }
        LOGGER.info("Post-dismantle residue sweep finished for {}: cleared {} leftover block(s) ({} in verify pass) across {} modified chunk(s) and {} stray entity(ies)",
                job.stationId, job.clearedBlocks, job.verifyClearedBlocks, job.modifiedChunks.size(), stray.size());

        if (!job.heldUntilTick.isEmpty()) {
            job.phase = Phase.FINAL_SETTLE;
            return false;
        }
        return true;
    }

    private static boolean sweepChunk(ServerLevel spaceLevel, LevelChunk chunk, CleanupJob job,
                                      List<AABB> protectedOtherStations, long deadline, boolean verifying) {
        int minSy = job.box.minY() >> 4;
        int maxSy = job.box.maxY() >> 4;
        int totalSections = maxSy - minSy + 1;

        while (job.sectionCursor < totalSections) {
            if (StationSectionSweep.expired(deadline) || !job.sectionSweep.advance(chunk, maxSy - job.sectionCursor,
                    job.box, deadline, (pos, state) -> removeResidue(spaceLevel, chunk, job,
                            protectedOtherStations, verifying, pos, state))) {
                return false;
            }
            job.sectionCursor++;
        }
        return true;
    }

    private static void removeResidue(ServerLevel spaceLevel, LevelChunk chunk, CleanupJob job,
                                      List<AABB> protectedOtherStations, boolean verifying, BlockPos pos, BlockState state) {
        if (state.is(HarbourSurvey.NATURAL) || isInsideAny(protectedOtherStations, pos)) {
            return;
        }
        BlockEntity be = chunk.getBlockEntity(pos);
        if (be != null) {
            Clearable.tryClear(be);
            spaceLevel.removeBlockEntity(pos);
        }
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        if (state.getBlock() instanceof ShipyardPartBlock) {
            flags |= 256; // Unbound's shipyard parts accept forced placement updates with this flag.
        }
        spaceLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), flags);
        if (!chunk.getBlockState(pos).isAir()) {
            chunk.setBlockState(pos, Blocks.AIR.defaultBlockState(), false);
            spaceLevel.getChunkSource().blockChanged(pos);
        }
        job.clearedBlocks++;
        job.currentChunkModified = true;
        if (verifying) {
            job.verifyClearedBlocks++;
        }
    }

    static List<AABB> collectOtherStationBoxes(MinecraftServer server, ServerLevel spaceLevel,
                                               String excludedId, AABB sweepArea) {
        Collection<OwnStation> all = OwnStations.of(server).all();
        if (all.isEmpty()) {
            return List.of();
        }
        var opt = TweaksConfig.options();
        ResourceKey<Level> dim = spaceLevel.dimension();
        List<AABB> boxes = new ArrayList<>();
        for (OwnStation other : all) {
            if (excludedId.equals(other.id()) || !StationBuildGuard.stationInDimension(other, dim)) {
                continue;
            }
            AABB box = StationBuildGuard.computeAllowedBox(spaceLevel, other, opt.stationBuildRadius());
            if (box.intersects(sweepArea)) {
                boxes.add(box);
            }
        }
        return boxes;
    }

    static boolean isInsideAny(List<AABB> boxes, BlockPos pos) {
        for (int i = 0; i < boxes.size(); i++) {
            if (StationBuildGuard.isBlockInside(boxes.get(i), pos)) {
                return true;
            }
        }
        return false;
    }

    private static void onServerStopped(ServerStoppedEvent event) {
        MinecraftServer server = event.getServer();
        Map<String, CleanupJob> jobs = ACTIVE.remove(server);
        if (jobs == null) {
            return;
        }
        for (CleanupJob job : jobs.values()) {
            job.releaseActiveTickets(server);
            CLEANING_IDS.remove(job.stationId);
        }
    }

    private enum Phase {
        WAITING_UNDO,
        SWEEPING,
        WAITING_VERIFY,
        VERIFYING,
        FINAL_SETTLE
    }

    private static final class CleanupJob {
        final UUID ticketOwner = UUID.randomUUID();
        final String stationId;
        final ResourceKey<Level> spaceKey;
        final Consumer<Integer> onCompleted;
        BoundingBox box;
        final List<ChunkPos> allChunks = new ArrayList<>();
        final Set<ChunkPos> knownChunks = new LinkedHashSet<>();
        final Set<ChunkPos> activeTickets = new LinkedHashSet<>();
        final Map<ChunkPos, Integer> heldUntilTick = new LinkedHashMap<>();
        final Set<ChunkPos> modifiedChunks = new LinkedHashSet<>();
        final StationSectionSweep sectionSweep = new StationSectionSweep();
        Phase phase;
        int chunkCursor;
        int sectionCursor;
        int clearedBlocks;
        int verifyClearedBlocks;
        boolean currentChunkModified;
        int ticksElapsed;
        int undoDoneTicks;
        int verifyWaitStartTick;
        int batchWaitStartTick;

        CleanupJob(String stationId, ResourceKey<Level> spaceKey, BoundingBox box,
                   boolean waitForUndo, Consumer<Integer> onCompleted) {
            this.stationId = stationId;
            this.spaceKey = spaceKey;
            this.box = box;
            this.phase = waitForUndo ? Phase.WAITING_UNDO : Phase.SWEEPING;
            this.onCompleted = onCompleted;
            rebuildChunkList();
        }

        void expandBox(BoundingBox extra) {
            if (extra == null) {
                return;
            }
            BoundingBox expanded = new BoundingBox(
                    Math.min(box.minX(), extra.minX()),
                    Math.min(box.minY(), extra.minY()),
                    Math.min(box.minZ(), extra.minZ()),
                    Math.max(box.maxX(), extra.maxX()),
                    Math.max(box.maxY(), extra.maxY()),
                    Math.max(box.maxZ(), extra.maxZ())
            );
            if (expanded.equals(box)) {
                return;
            }
            box = expanded;
            rebuildChunkList();
            // The new bounds may expose blocks in chunks and rows already visited.
            chunkCursor = 0;
            sectionCursor = 0;
            sectionSweep.reset();
            currentChunkModified = false;
            batchWaitStartTick = ticksElapsed;
            if (phase != Phase.WAITING_UNDO) {
                phase = Phase.SWEEPING;
            }
        }

        private void rebuildChunkList() {
            int minCx = box.minX() >> 4;
            int maxCx = box.maxX() >> 4;
            int minCz = box.minZ() >> 4;
            int maxCz = box.maxZ() >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    ChunkPos cp = new ChunkPos(cx, cz);
                    if (knownChunks.add(cp)) {
                        allChunks.add(cp);
                    }
                }
            }
        }

        void acquireNextBatch(ServerLevel spaceLevel) {
            int limit = Math.min(allChunks.size(), chunkCursor + CHUNK_BATCH_SIZE);
            for (int i = chunkCursor; i < limit; i++) {
                ChunkPos cp = allChunks.get(i);
                heldUntilTick.remove(cp);
                if (activeTickets.add(cp)) {
                    spaceLevel.getChunkSource().addRegionTicket(CLEANUP_TICKET, cp, TICKET_RADIUS, ticketOwner);
                }
            }
            if (!activeTickets.isEmpty()) {
                spaceLevel.resetEmptyTime();
            }
        }

        void refreshActiveTickets(ServerLevel spaceLevel) {
            for (ChunkPos cp : activeTickets) {
                spaceLevel.getChunkSource().addRegionTicket(CLEANUP_TICKET, cp, TICKET_RADIUS, ticketOwner);
            }
            spaceLevel.resetEmptyTime();
        }

        void releaseOrHoldChunkTicket(ServerLevel spaceLevel, ChunkPos cp, boolean modified) {
            if (!activeTickets.contains(cp)) {
                return;
            }
            if (modified) {
                heldUntilTick.put(cp, ticksElapsed + MODIFIED_TICKET_HOLD_TICKS);
                return;
            }
            if (!heldUntilTick.containsKey(cp)) {
                activeTickets.remove(cp);
                spaceLevel.getChunkSource().removeRegionTicket(CLEANUP_TICKET, cp, TICKET_RADIUS, ticketOwner);
            }
        }

        void releaseExpiredHeldTickets(ServerLevel spaceLevel) {
            if (heldUntilTick.isEmpty()) {
                return;
            }
            Iterator<Map.Entry<ChunkPos, Integer>> it = heldUntilTick.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<ChunkPos, Integer> entry = it.next();
                if (ticksElapsed >= entry.getValue()) {
                    ChunkPos cp = entry.getKey();
                    it.remove();
                    if (activeTickets.remove(cp)) {
                spaceLevel.getChunkSource().removeRegionTicket(CLEANUP_TICKET, cp, TICKET_RADIUS, ticketOwner);
                    }
                }
            }
        }

        void releaseActiveTickets(MinecraftServer server) {
            heldUntilTick.clear();
            if (activeTickets.isEmpty()) {
                return;
            }
            ServerLevel spaceLevel = server.getLevel(spaceKey);
            if (spaceLevel != null) {
                for (ChunkPos cp : activeTickets) {
                    spaceLevel.getChunkSource().removeRegionTicket(CLEANUP_TICKET, cp, TICKET_RADIUS, ticketOwner);
                }
            }
            activeTickets.clear();
        }
    }
}
