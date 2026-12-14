package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import me.moltea.unbound.notice.Notice;
import me.moltea.unbound.space.ShipTravel;
import me.moltea.unbound.space.SpaceMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3d;
import org.slf4j.Logger;

final class PhysicsSpaceflightManager {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int NOTICE_INTERVAL = 80;
    private static final int CONNECTION_CHECK_INTERVAL = 10;
    private static final Map<MinecraftServer, PhysicsSpaceflightManager> SERVERS = new IdentityHashMap<>();

    private final List<Pending> pending = new ArrayList<>();
    private final Map<UUID, Integer> arrivals = new HashMap<>();
    private final Map<UUID, Integer> failures = new HashMap<>();
    private final Map<NoticeKey, Integer> notices = new HashMap<>();
    private final Map<ServerLevel, SableConnectionGraph> connections = new IdentityHashMap<>();
    private final Vector3d velocity = new Vector3d();
    // A transferred or reloaded plot can keep its UUID, but must start a new movement segment.
    private Map<ServerSubLevel, Vec3> previous = new IdentityHashMap<>();
    private Map<ServerSubLevel, Vec3> positions = new IdentityHashMap<>();

    private PhysicsSpaceflightManager() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(PhysicsSpaceflightManager::onTick);
        NeoForge.EVENT_BUS.addListener(PhysicsSpaceflightManager::onStopping);
        NeoForge.EVENT_BUS.addListener(SableTrackingCleanup::onDimensionChange);
    }

    private static void onTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        SERVERS.computeIfAbsent(server, key -> new PhysicsSpaceflightManager()).tick(server);
    }

    private static void onStopping(ServerStoppingEvent event) {
        CreateKineticsRecovery.clear(event.getServer());
        var manager = SERVERS.remove(event.getServer());
        if (manager != null) {
            manager.pending.forEach(Pending::release);
            manager.pending.clear();
        }
    }

    static void cancelPending(MinecraftServer server) {
        var manager = SERVERS.get(server);
        if (manager != null) {
            manager.cancelPending(server.getTickCount());
        }
    }

    private void cancelPending(int tick) {
        for (Pending flight : pending) {
            flight.release();
            notifyCrew(crew(flight.root().getLevel().players(), flight.group()), tick,
                    Component.translatable(UnboundPhysicsRoutes.MESSAGE + "disabled"));
        }
        pending.clear();
    }

    private void tick(MinecraftServer server) {
        int tick = server.getTickCount();
        connections.clear();
        CreateKineticsRecovery.tick(server);
        var options = TweaksConfig.physicsSpaceflight();
        if (!options.enabled()) {
            cancelPending(tick);
        } else {
            finishPending(tick);
        }
        if ((tick & 1) != 0) {
            return;
        }
        // Keep the elapsed time so changing the cooldown also affects ships already in flight.
        arrivals.values().removeIf(arrival -> tick - arrival >= 1200);
        failures.values().removeIf(failure -> tick - failure >= NOTICE_INTERVAL);
        notices.values().removeIf(notice -> tick - notice >= NOTICE_INTERVAL);

        Map<ServerLevel, List<ServerPlayer>> levels = new IdentityHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isSpectator() && player.isAlive()) {
                levels.computeIfAbsent(player.serverLevel(), key -> new ArrayList<>()).add(player);
            }
        }
        Set<ServerSubLevel> checked = new HashSet<>();
        for (Pending flight : pending) {
            checked.addAll(flight.group());
        }
        levels.forEach((level, players) -> scan(level, players, checked, tick));
        var retained = previous;
        previous = positions;
        positions = retained;
        positions.clear();
    }

    private void scan(ServerLevel level, List<ServerPlayer> players, Set<ServerSubLevel> checked, int tick) {
        boolean space = SpaceMap.isSpace(level);
        if (!space && !ShipTravel.leadsToSpace(level)) {
            return;
        }
        var container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        int exitHeight = space ? 0 : ShipTravel.exitHeight(level);
        var options = TweaksConfig.physicsSpaceflight();
        var bodies = space ? SpaceMap.bodies(level.dimension()) : List.<SpaceMap.Body>of();
        for (var subLevel : container.getAllSubLevels()) {
            if (!(subLevel instanceof ServerSubLevel root) || root.isRemoved()) {
                continue;
            }
            var anchor = root.logicalPose().position();
            Vec3 last = space ? previous.get(root) : null;
            Vec3 current = null;
            if (space) {
                // Keep the previous sample for stationary plots, including ships still on cooldown.
                current = last != null && last.x == anchor.x() && last.y == anchor.y() && last.z == anchor.z()
                        ? last : new Vec3(anchor.x(), anchor.y(), anchor.z());
                positions.put(root, current);
            } else if (anchor.y() < exitHeight) {
                continue;
            }
            if (checked.contains(root) || (options.enabled() && coolingDown(root, tick, options.cooldownTicks()))) {
                continue;
            }
            UnboundPhysicsRoutes.Route route;
            if (space) {
                route = UnboundPhysicsRoutes.reentry(level, bodies, last != null ? last : current, current);
            } else {
                RigidBodyHandle handle = RigidBodyHandle.of(root);
                if (handle == null || !handle.isValid() || handle.getLinearVelocity(velocity).y <= 0.05) {
                    continue;
                }
                route = UnboundPhysicsRoutes.departure(level, anchor.x(), anchor.z());
            }
            if (route == null) {
                continue;
            }
            var group = connections(level).group(root);
            boolean alreadyChecked = group.stream().anyMatch(checked::contains);
            checked.addAll(group);
            if (alreadyChecked || (options.enabled()
                    && group.stream().anyMatch(member -> coolingDown(member, tick, options.cooldownTicks())))) {
                continue;
            }
            var playersAboard = crew(players, group);
            if (playersAboard.isEmpty()) {
                continue;
            }
            Component denial = route.denial(playersAboard, options);
            if (denial != null) {
                notifyCrew(playersAboard, tick, denial);
                continue;
            }
            try {
                SableDimensionWarper.preflight(container, SubLevelContainer.getContainer(route.target()), route.target(), group);
                var preload = new PhysicsArrivalPreload(route.target(), root.getUniqueId());
                try {
                    preload.update(landingFootprint(root, group, route));
                    pending.add(new Pending(root, group, route, tick, preload, new PhysicsFlightTransition(level, route)));
                } catch (RuntimeException exception) {
                    preload.release();
                    fail(group, root, playersAboard, tick, "engine", exception);
                }
            } catch (SableDimensionWarper.Rejected rejection) {
                fail(group, root, playersAboard, tick, rejection.reason(), rejection);
            }
        }
    }

    private void finishPending(int tick) {
        Iterator<Pending> iterator = pending.iterator();
        while (iterator.hasNext()) {
            Pending flight = iterator.next();
            boolean waiting = false;
            List<ServerPlayer> crew = List.of();
            try {
                ServerLevel source = flight.root().getLevel();
                var container = SubLevelContainer.getContainer(source);
                if (container == null || flight.group().stream().anyMatch(member -> !SableDimensionWarper.live(container, member))) {
                    continue;
                }
                crew = crew(source.players(), flight.group());
                if (crew.isEmpty()) {
                    continue;
                }
                Component denial = flight.route().denial(crew, TweaksConfig.physicsSpaceflight());
                if (denial != null) {
                    notifyCrew(crew, tick, denial);
                    continue;
                }
                // Individual plots and crew are checked every tick. Rebuild connectivity periodically and again before moving.
                int elapsed = tick - flight.started();
                boolean checkedConnections = elapsed % CONNECTION_CHECK_INTERVAL == 0;
                if (checkedConnections && !connections(source).group(flight.root()).equals(flight.group())) {
                    continue;
                }
                var preload = flight.preload();
                preload.update(landingFootprint(flight.root(), flight.group(), flight.route()));
                if (!preload.ready()) {
                    flight.transition().cancel();
                    if (elapsed < PhysicsArrivalPreload.TIMEOUT_TICKS) {
                        waiting = true;
                    } else {
                        LOGGER.warn("Sable flight {} timed out after {} ticks loading {} -> {} at {} ({})",
                                flight.root().getUniqueId(), elapsed, source.dimension().location(),
                                flight.route().target().dimension().location(), flight.route().arrival(), preload.waitingSummary());
                        fail(flight.group(), flight.root(), crew, tick, "chunk_timeout", null);
                    }
                    continue;
                }
                if (!flight.transition().ready(crew, tick)) {
                    waiting = true;
                    continue;
                }
                if (!checkedConnections && !connections(source).group(flight.root()).equals(flight.group())) {
                    continue;
                }
                int moved;
                try {
                    moved = SableDimensionWarper.warp(flight.root(), flight.group(), flight.route(), crew);
                } finally {
                    connections.remove(source);
                    connections.remove(flight.route().target());
                }
                if (moved > 0) {
                    flight.transition().finish(flight.route().target());
                    for (ServerSubLevel member : flight.group()) {
                        arrivals.put(member.getUniqueId(), tick);
                        previous.remove(member);
                    }
                    for (ServerPlayer player : crew) {
                        player.displayClientMessage(Component.translatable(UnboundPhysicsRoutes.MESSAGE
                                + (flight.route().reentry() ? "arrived_planet" : "arrived_space"),
                                SpaceMap.name(flight.route().body())), true);
                    }
                } else if (TweaksConfig.physicsSpaceflight().enabled()) {
                    fail(flight.group(), flight.root(), crew, tick, "engine", null);
                } else {
                    notifyCrew(crew, tick, Component.translatable(UnboundPhysicsRoutes.MESSAGE + "disabled"));
                }
            } catch (SableDimensionWarper.Rejected rejection) {
                fail(flight.group(), flight.root(), crew, tick, rejection.reason(), rejection);
            } catch (RuntimeException exception) {
                fail(flight.group(), flight.root(), crew, tick, "engine", exception);
            } finally {
                if (!waiting) {
                    iterator.remove();
                    flight.release();
                }
            }
        }
    }

    private SableConnectionGraph connections(ServerLevel level) {
        return connections.computeIfAbsent(level, SableConnectionGraph::new);
    }

    private boolean coolingDown(ServerSubLevel member, int tick, int cooldown) {
        Integer arrival = arrivals.get(member.getUniqueId());
        return failures.containsKey(member.getUniqueId()) || (arrival != null && tick - arrival < cooldown);
    }

    private void fail(Set<ServerSubLevel> group, ServerSubLevel root, List<ServerPlayer> crew, int tick, String reason,
                      RuntimeException exception) {
        if (exception instanceof SableDimensionWarper.Rejected) {
            LOGGER.warn("Sable flight {} rejected: {}", root.getUniqueId(), exception.getMessage());
        } else if (exception != null) {
            LOGGER.warn("Failed to prepare Sable flight {}", root.getUniqueId(), exception);
        }
        for (ServerSubLevel member : group) {
            failures.put(member.getUniqueId(), tick);
        }
        notifyCrew(crew, tick, Component.translatable(UnboundPhysicsRoutes.MESSAGE + reason));
    }

    private void notifyCrew(List<ServerPlayer> crew, int tick, Component message) {
        String translation = ((TranslatableContents) message.getContents()).getKey();
        for (ServerPlayer player : crew) {
            NoticeKey key = new NoticeKey(player.getUUID(), translation);
            Integer last = notices.get(key);
            if (last == null || tick - last >= NOTICE_INTERVAL) {
                player.displayClientMessage(message, true);
                if (!translation.equals(UnboundPhysicsRoutes.MESSAGE + "disabled")) {
                    Notice.send(player, Notice.Kind.DENY, message);
                }
                notices.put(key, tick);
            }
        }
    }

    private record NoticeKey(UUID player, String message) {}

    private static List<ServerPlayer> crew(List<ServerPlayer> players, Set<ServerSubLevel> group) {
        return players.stream().filter(player -> player.isAlive() && !player.isSpectator())
                .filter(player -> SableDimensionWarper.aboard(player, group)).toList();
    }

    private static Set<ChunkPos> landingFootprint(ServerSubLevel root, Set<ServerSubLevel> group,
                                                  UnboundPhysicsRoutes.Route route) {
        Set<ChunkPos> centers = new LinkedHashSet<>();
        var anchor = root.logicalPose().position();
        var arrival = route.arrival();
        double dx = arrival.x - anchor.x();
        double dz = arrival.z - anchor.z();
        for (ServerSubLevel member : group) {
            // Match the margin used when finding entities aboard the ship.
            var box = member.boundingBox().toMojang().inflate(4, 0, 4).move(dx, 0, dz);
            ChunkPos min = new ChunkPos(BlockPos.containing(box.minX, 0, box.minZ));
            ChunkPos max = new ChunkPos(BlockPos.containing(box.maxX, 0, box.maxZ));
            for (int x = min.x; x <= max.x; x++) {
                for (int z = min.z; z <= max.z; z++) {
                    centers.add(new ChunkPos(x, z));
                }
            }
        }
        centers.add(new ChunkPos(BlockPos.containing(arrival)));
        return centers;
    }

    private record Pending(ServerSubLevel root, Set<ServerSubLevel> group, UnboundPhysicsRoutes.Route route,
                           int started, PhysicsArrivalPreload preload, PhysicsFlightTransition transition) {
        void release() {
            preload.release();
            transition.cancel();
        }
    }
}
