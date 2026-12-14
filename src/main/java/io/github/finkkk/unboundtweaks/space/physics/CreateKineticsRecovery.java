package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

final class CreateKineticsRecovery {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, List<Job>> JOBS = new IdentityHashMap<>();
    private static final Set<Class<?>> REPORTED = new HashSet<>();
    private static Api api;
    private static boolean resolved;

    private CreateKineticsRecovery() {}

    static Snapshot capture(Set<ServerSubLevel> group, int plotYOffset) {
        Api create = findApi();
        if (create == null) {
            return new Snapshot(List.of(), false);
        }
        List<Bearing> running = new ArrayList<>();
        for (ServerSubLevel member : group) {
            for (var holder : member.getPlot().getLoadedChunks()) {
                for (BlockEntity block : holder.getChunk().getBlockEntities().values()) {
                    if (create.bearing().isInstance(block) && !block.isRemoved()) {
                        try {
                            if ((boolean) create.isRunning().invoke(block)) {
                                running.add(new Bearing(member.getUniqueId(), block.getBlockPos().offset(0, plotYOffset, 0)));
                            }
                        } catch (ReflectiveOperationException | RuntimeException exception) {
                            report(block, exception);
                        }
                    }
                }
            }
        }
        return new Snapshot(running, true);
    }

    private static Api findApi() {
        if (!resolved) {
            resolved = true;
            if (ModList.get().isLoaded("create")) {
                try {
                    Class<?> bearing = Class.forName("com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity");
                    Class<?> kinetic = Class.forName("com.simibubi.create.content.kinetics.base.KineticBlockEntity");
                    api = new Api(bearing, bearing.getMethod("isRunning"), bearing.getMethod("assemble"), kinetic,
                            kinetic.getMethod("getTheoreticalSpeed"), kinetic.getMethod("hasSource"), kinetic.getMethod("attachKinetics"));
                } catch (ReflectiveOperationException | LinkageError exception) {
                    LOGGER.warn("Create kinetics recovery is unavailable", exception);
                }
            }
        }
        return api;
    }

    static void tick(MinecraftServer server) {
        var jobs = JOBS.get(server);
        if (jobs == null) {
            return;
        }
        int now = server.getTickCount();
        jobs.removeIf(job -> {
            if (now - job.due() < 0) {
                return false;
            }
            job.apply();
            return true;
        });
        if (jobs.isEmpty()) {
            JOBS.remove(server);
        }
    }

    static void clear(MinecraftServer server) {
        JOBS.remove(server);
    }

    record Snapshot(List<Bearing> bearings, boolean active) {
        void schedule(ServerLevel arrival, Set<ServerSubLevel> group) {
            if (!active) {
                return;
            }
            var server = arrival.getServer();
            var jobs = JOBS.computeIfAbsent(server, ignored -> new ArrayList<>());
            var container = SubLevelContainer.getContainer(arrival);
            var plots = group.stream().map(member -> container.getSubLevel(member.getUniqueId()))
                    .filter(ServerSubLevel.class::isInstance).map(ServerSubLevel.class::cast).toList();
            int tick = server.getTickCount();
            if (!bearings.isEmpty()) {
                jobs.add(new Job(arrival, plots, bearings, tick + 2));
            }
            jobs.add(new Job(arrival, plots, List.of(), tick + 5));
        }
    }

    private record Job(ServerLevel arrival, List<ServerSubLevel> plots, List<Bearing> bearings, int due) {
        void apply() {
            var container = SubLevelContainer.getContainer(arrival);
            if (container == null) {
                return;
            }
            for (ServerSubLevel member : plots) {
                if (!SableDimensionWarper.live(container, member)) {
                    continue;
                }
                if (bearings.isEmpty()) {
                    for (var holder : member.getPlot().getLoadedChunks()) {
                        for (BlockEntity block : List.copyOf(holder.getChunk().getBlockEntities().values())) {
                            recoverBlock(block, false);
                        }
                    }
                } else {
                    for (Bearing bearing : bearings) {
                        if (bearing.plot().equals(member.getUniqueId())) {
                            recoverBlock(arrival.getBlockEntity(bearing.position()), true);
                        }
                    }
                }
            }
        }
    }

    private static void recoverBlock(BlockEntity block, boolean assemble) {
        if (block == null || block.isRemoved()) {
            return;
        }
        try {
            if (assemble && api.bearing().isInstance(block) && !(boolean) api.isRunning().invoke(block)) {
                api.assemble().invoke(block);
            } else if (!assemble && api.kinetic().isInstance(block)
                    && (float) api.theoreticalSpeed().invoke(block) == 0 && !(boolean) api.hasSource().invoke(block)) {
                api.attachKinetics().invoke(block);
            }
        } catch (ReflectiveOperationException | RuntimeException exception) {
            report(block, exception);
        }
    }

    private static void report(BlockEntity block, Exception exception) {
        if (REPORTED.add(block.getClass())) {
            LOGGER.warn("Could not recover Create block entity {} at {}", block.getClass().getName(), block.getBlockPos(), exception);
        }
    }

    record Bearing(UUID plot, BlockPos position) {}

    private record Api(Class<?> bearing, Method isRunning, Method assemble, Class<?> kinetic, Method theoreticalSpeed,
                       Method hasSource, Method attachKinetics) {}
}
