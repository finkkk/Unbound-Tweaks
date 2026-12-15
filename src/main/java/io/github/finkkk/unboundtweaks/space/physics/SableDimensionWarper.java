package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer;
import dev.ryanhcode.sable.util.SableNBTUtils;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.slf4j.Logger;

final class SableDimensionWarper {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static MethodHandle delegate;
    private static MethodHandle dimensionalRemove;

    private SableDimensionWarper() {}

    static Set<ServerSubLevel> connectedGroup(ServerSubLevel root) {
        return new SableConnectionGraph(root.getLevel()).group(root);
    }

    static boolean aboard(Entity entity, Collection<ServerSubLevel> group) {
        if (group.contains(Sable.HELPER.getTrackingOrVehicleSubLevel(entity))
                || group.contains(Sable.HELPER.getTrackingOrVehicleSubLevel(entity.getRootVehicle()))
                || group.contains(Sable.HELPER.getContaining(entity.getRootVehicle()))) {
            return true;
        }
        Vec3 pos = Sable.HELPER.projectOutOfSubLevel(entity.level(), entity.position());
        for (ServerSubLevel member : group) {
            var bounds = member.getPlot().getBoundingBox();
            Vec3 local = member.logicalPose().transformPositionInverse(pos);
            if (local.x >= bounds.minX() - 1 && local.x <= bounds.maxX() + 2
                    && local.y >= bounds.minY() && local.y <= bounds.maxY() + 4
                    && local.z >= bounds.minZ() - 1 && local.z <= bounds.maxZ() + 2) {
                return true;
            }
        }
        return false;
    }

    static int warp(ServerSubLevel root, Set<ServerSubLevel> group, UnboundPhysicsRoutes.Route route,
                    Collection<ServerPlayer> crew) {
        ServerLevel source = root.getLevel();
        ServerLevel target = route.target();
        if (!TweaksConfig.physicsSpaceflight().enabled() || source == target || group.isEmpty()) {
            return 0;
        }
        var sourceContainer = SubLevelContainer.getContainer(source);
        var targetContainer = SubLevelContainer.getContainer(target);
        int plotYOffset = preflight(sourceContainer, targetContainer, target, group);
        boolean delegated = SablePresence.isDimensionalSableLoaded();
        if (delegated && plotYOffset != 0 && !supportsNativeRemoval(root)) {
            throw new Rejected("engine", "Dimensional Sable does not provide its shared-slot removal marker");
        }
        var recovery = CreateKineticsRecovery.capture(group, plotYOffset);
        var quota = SableQuotaTransfer.capture(source.getServer(), group);
        var wiring = DriveByWireTransfer.capture(source, group, plotYOffset);
        boolean externalEngine = delegated && plotYOffset == 0;
        int moved = 0;
        try {
            moved = externalEngine
                    ? warpDelegated(root, group, route, crew)
                    : warpNative(root, group, sourceContainer, targetContainer, route, crew, plotYOffset, delegated, wiring);
        } finally {
            // A destination rollback also removes plots. Restore quota data to whichever copy actually survived.
            quota.reconcile(sourceContainer, targetContainer, moved > 0);
        }
        for (ServerPlayer player : crew) {
            if (player.level() == target) {
                SablePlayerMoveGuard.arm(player);
            }
        }
        if (moved > 0) {
            if (externalEngine) {
                try {
                    wiring.install(target, targetContainer);
                } catch (RuntimeException exception) {
                    LOGGER.error("Could not restore Drive By Wire connections after transfer of {}", root.getUniqueId(), exception);
                }
            }
            wiring.rebaseCarriedControllers(target, crew);
            recovery.schedule(target, group);
        }
        return moved;
    }

    static int preflight(ServerSubLevelContainer sourceContainer, ServerSubLevelContainer targetContainer,
                         ServerLevel target, Set<ServerSubLevel> group) {
        if (sourceContainer == null || targetContainer == null
                || sourceContainer.getLogPlotSize() != targetContainer.getLogPlotSize()
                || !sourceContainer.getOrigin().equals(targetContainer.getOrigin())) {
            throw new Rejected("grid", "Incompatible Sable containers for " + target.dimension().location());
        }
        int firstSection = Integer.MAX_VALUE;
        int lastSection = Integer.MIN_VALUE;
        for (ServerSubLevel member : group) {
            var plot = member.getPlot().plotPos;
            int x = plot.x - sourceContainer.getOrigin().x;
            int z = plot.z - sourceContainer.getOrigin().y;
            int side = 1 << targetContainer.getLogSideLength();
            if (!live(sourceContainer, member) || x < 0 || z < 0 || x >= side || z >= side) {
                throw new Rejected("grid", "Invalid plot " + plot + " for " + target.dimension().location());
            }
            if (targetContainer.getOccupancy().get(targetContainer.getIndex(x, z))
                    || targetContainer.getSubLevel(member.getUniqueId()) != null) {
                throw new Rejected("occupied", "Destination plot " + plot + " is occupied in " + target.dimension().location());
            }
            var bounds = member.getPlot().getBoundingBox();
            firstSection = Math.min(firstSection, SectionPos.blockToSectionCoord(bounds.minY()));
            lastSection = Math.max(lastSection, SectionPos.blockToSectionCoord(bounds.maxY()));
        }
        int minimumShift = target.getMinSection() - firstSection;
        int maximumShift = target.getMaxSection() - 1 - lastSection;
        if (minimumShift > maximumShift) {
            throw new Rejected("height", "Source plot sections " + firstSection + ".." + lastSection
                    + " cannot fit in " + target.dimension().location() + " sections "
                    + target.getMinSection() + ".." + (target.getMaxSection() - 1));
        }
        return SectionPos.sectionToBlockCoord(Math.max(minimumShift, Math.min(0, maximumShift)));
    }

    private static int warpDelegated(ServerSubLevel root, Set<ServerSubLevel> group, UnboundPhysicsRoutes.Route route,
                                     Collection<ServerPlayer> crew) {
        Vector3d offset = route.targetPosition().sub(root.logicalPose().position());
        Map<UUID, EntityMove> entities = collectEntities(root.getLevel(), group, crew, offset, 0);
        var arrivals = new DelegatedArrivals(route.target(), entities, !route.reentry());
        var sourceContainer = SubLevelContainer.getContainer(root.getLevel());
        var targetContainer = SubLevelContainer.getContainer(route.target());
        Set<UUID> before = existingDestinationPlots(targetContainer, group);
        int transferred;
        NeoForge.EVENT_BUS.register(arrivals);
        try {
            if (delegate == null) {
                delegate = resolveDelegate();
            }
            if (!TweaksConfig.physicsSpaceflight().enabled()) {
                return 0;
            }
            transferred = (int) delegate.invokeExact(root, List.copyOf(group), route.target(), route.targetPosition(), new Quaterniond());
            if (transferred <= 0) {
                rollbackPlotsIfSourceIntact(root, group, sourceContainer, targetContainer, before, entities);
                return 0;
            }
        } catch (Throwable exception) {
            if (exception instanceof Error error && !(error instanceof LinkageError)) {
                throw error;
            }
            LOGGER.error("Dimensional Sable could not transfer structure {}", root.getUniqueId(), exception);
            rollbackPlotsIfSourceIntact(root, group, sourceContainer, targetContainer, before, entities);
            return 0;
        } finally {
            NeoForge.EVENT_BUS.unregister(arrivals);
        }
        // Dimensional Sable looks up arrivals by UUID immediately after teleporting.
        // A freshly joined entity can still be invisible to that lookup in the same tick.
        entities.values().removeIf(move -> move.current.level() != route.target() || move.current.isRemoved());
        if (!route.reentry()) {
            limitDelegatedDeparture(targetContainer, group);
            for (EntityMove move : entities.values()) {
                move.current.setDeltaMovement(PhysicsArrivalMotion.limitPassenger(move.current.getDeltaMovement()));
            }
        }
        restoreRiding(entities);
        return transferred;
    }

    private static void limitDelegatedDeparture(ServerSubLevelContainer target, Set<ServerSubLevel> sourceGroup) {
        List<ServerSubLevel> arrivals = new ArrayList<>(sourceGroup.size());
        for (ServerSubLevel member : sourceGroup) {
            if (target.getSubLevel(member.getUniqueId()) instanceof ServerSubLevel arrived && !arrived.isRemoved()) {
                arrivals.add(arrived);
            }
        }
        double scale = PhysicsArrivalMotion.groupScale(arrivals);
        if (scale >= 1.0) {
            return;
        }
        for (ServerSubLevel member : arrivals) {
            var handle = RigidBodyHandle.of(member);
            if (handle != null && handle.isValid()) {
                var velocity = handle.getLinearVelocity(new Vector3d());
                if (velocity.isFinite()) {
                    handle.addLinearAndAngularVelocity(velocity.mul(scale - 1.0), new Vector3d());
                }
            }
        }
    }

    private static MethodHandle resolveDelegate() throws ReflectiveOperationException {
        var lookup = MethodHandles.publicLookup();
        var signature = MethodType.methodType(int.class, ServerSubLevel.class, List.class, ServerLevel.class,
                Vector3d.class, Quaterniond.class);
        try {
            return lookup.findStatic(Class.forName("dev.egg.dimensionalsable.SubLevelWarper"), "warpConnectedSubLevels", signature);
        } catch (ClassNotFoundException | NoSuchMethodException missingCurrent) {
            var legacy = lookup.findStatic(Class.forName("dev.egg.SubLevelWarper"), "WarpSubLevel",
                    MethodType.methodType(int.class, ServerSubLevel.class, Level.class, Vector3d.class));
            var adapted = legacy.asType(MethodType.methodType(int.class, ServerSubLevel.class, ServerLevel.class, Vector3d.class));
            return MethodHandles.dropArguments(MethodHandles.dropArguments(adapted, 1, List.class), 4, Quaterniond.class);
        }
    }

    private static int warpNative(ServerSubLevel root, Set<ServerSubLevel> group, ServerSubLevelContainer sourceContainer,
                                  ServerSubLevelContainer targetContainer, UnboundPhysicsRoutes.Route route,
                                  Collection<ServerPlayer> crew, int plotYOffset, boolean delegatedOccupancy,
                                  DriveByWireTransfer wiring) {
        ServerLevel source = root.getLevel();
        ServerLevel target = route.target();
        Vector3d anchor = new Vector3d(root.logicalPose().position());
        Vector3d destination = route.targetPosition();
        Vector3d offset = new Vector3d(destination).sub(anchor);
        var transform = new PlotBlockEntityTransform(source, target, anchor, destination, new Quaterniond(), plotYOffset, group);
        Set<UUID> before = existingDestinationPlots(targetContainer, group);
        List<PreparedPlot> prepared = new ArrayList<>(group.size());
        Map<UUID, EntityMove> entities = new LinkedHashMap<>();
        boolean movingEntities = false;
        try {
            double entryScale = route.reentry() ? 1.0 : PhysicsArrivalMotion.groupScale(group);
            for (ServerSubLevel member : group) {
                prepared.add(preparePlot(member, offset, transform, entryScale, !route.reentry()));
            }
            entities = collectEntities(source, group, crew, offset, plotYOffset);
            for (EntityMove move : entities.values()) {
                if (target.getEntity(move.original().getUUID()) != null) {
                    throw new IllegalStateException("Entity UUID already present at destination");
                }
            }
            if (!TweaksConfig.physicsSpaceflight().enabled()) {
                return 0;
            }
            for (PreparedPlot plot : prepared) {
                ServerSubLevel loaded = SubLevelSerializer.fullyLoad(target, plot.data());
                if (loaded == null) {
                    throw new IllegalStateException("Sable refused destination plot " + plot.data().uuid());
                }
            }
            for (PreparedPlot plot : prepared) {
                var handle = RigidBodyHandle.of((ServerSubLevel) targetContainer.getSubLevel(plot.data().uuid()));
                if (handle == null || !handle.isValid()) {
                    throw new IllegalStateException("Destination rigid body is unavailable");
                }
                // The stock serializer attenuates velocities on load. A dimensional hop is live flight.
                handle.addLinearAndAngularVelocity(new Vector3d(plot.linear()).sub(handle.getLinearVelocity()),
                        new Vector3d(plot.angular()).sub(handle.getAngularVelocity()));
            }
            if (!TweaksConfig.physicsSpaceflight().enabled()) {
                removeStagedPlots(targetContainer, before, group, delegatedOccupancy);
                return 0;
            }
            wiring.install(target, targetContainer);
            movingEntities = true;
            for (EntityMove move : entities.values()) {
                move.original().stopRiding();
            }
            for (EntityMove move : entities.values()) {
                Vec3 motion = route.reentry() ? move.velocity : PhysicsArrivalMotion.limitPassenger(move.velocity);
                move.transfer(target, move.destination(), motion);
            }
            restoreRiding(entities);
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not transfer Sable structure {}", root.getUniqueId(), exception);
            if (movingEntities && !rollbackEntities(entities, source)) {
                // A third-party teleport veto can also reject rollback. Keep the landing plots
                // if a passenger is still there, and avoid a second attempt on the source group.
                LOGGER.error("Could not return all entities to Sable structure {}", root.getUniqueId());
                return 0;
            }
            removeStagedPlots(targetContainer, before, group, delegatedOccupancy);
            return 0;
        }
        boolean clean = true;
        for (ServerSubLevel member : List.copyOf(group).reversed()) {
            clean &= remove(sourceContainer, member, delegatedOccupancy);
        }
        if (!clean) {
            // Riders and hulls are already at the destination. Complete the cooldown and machine recovery there.
            LOGGER.error("Sable flight {} arrived but left one or more source plots behind", root.getUniqueId());
        }
        return group.size();
    }

    private static PreparedPlot preparePlot(ServerSubLevel member, Vector3d offset, PlotBlockEntityTransform transform,
                                            double entryScale, boolean enteringSpace) {
        RigidBodyHandle handle = RigidBodyHandle.of(member);
        if (handle == null || !handle.isValid()) {
            throw new IllegalStateException("Source rigid body is unavailable");
        }
        Vector3d linear = handle.getLinearVelocity(new Vector3d());
        if (enteringSpace) {
            PhysicsArrivalMotion.limitBody(linear, entryScale);
        }
        Vector3d angular = handle.getAngularVelocity(new Vector3d());
        var tag = SubLevelSerializer.toData(member, List.of()).fullTag().copy();
        Pose3d pose = SableNBTUtils.readPose3d(tag.getCompound("pose"));
        pose.position().add(offset);
        pose.rotationPoint().add(0, transform.plotYOffset(), 0);
        tag.put("pose", SableNBTUtils.writePose3d(pose));
        tag.put("linear_velocity", SableNBTUtils.writeVector3d(linear));
        tag.put("angular_velocity", SableNBTUtils.writeVector3d(angular));
        transform.prepare(tag.getCompound("plot"));
        if (tag.contains("user_data")) {
            transform.transformReferences(tag.getCompound("user_data"), false);
        }
        SubLevelData data = SubLevelSerializer.fromData(tag);
        if (data == null) {
            throw new IllegalStateException("Sable refused serialized plot " + member.getUniqueId());
        }
        return new PreparedPlot(data, linear, angular);
    }

    private static Map<UUID, EntityMove> collectEntities(ServerLevel source, Set<ServerSubLevel> group,
                                                         Collection<ServerPlayer> crew, Vector3d offset, int plotYOffset) {
        Set<Entity> roots = new LinkedHashSet<>();
        for (ServerSubLevel member : group) {
            roots.addAll(source.getEntities((Entity) null, member.boundingBox().toMojang().inflate(4), entity -> aboard(entity, group)));
            for (var chunk : member.getPlot().getLoadedChunks()) {
                var pos = chunk.getPos();
                roots.addAll(source.getEntities(null, new AABB(pos.getMinBlockX(), source.getMinBuildHeight(),
                        pos.getMinBlockZ(), pos.getMaxBlockX() + 1, source.getMaxBuildHeight(), pos.getMaxBlockZ() + 1)));
            }
        }
        roots.addAll(crew);
        Map<UUID, EntityMove> moves = new LinkedHashMap<>();
        for (Entity entity : roots) {
            entity.getRootVehicle().getSelfAndPassengers().forEach(passenger ->
                    moves.computeIfAbsent(passenger.getUUID(), key -> {
                        Vec3 pos = passenger.position();
                        boolean plotLocal = !(passenger instanceof ServerPlayer)
                                && Sable.HELPER.getContaining(source, pos) instanceof ServerSubLevel member && group.contains(member);
                        Vec3 destination = plotLocal ? pos.add(0, plotYOffset, 0) : Sable.HELPER.projectOutOfSubLevel(source, pos)
                                .add(offset.x, offset.y, offset.z);
                        return new EntityMove(passenger, destination);
                    }));
        }
        return moves;
    }

    static boolean live(ServerSubLevelContainer container, ServerSubLevel member) {
        return !member.isRemoved() && container.getSubLevel(member.getUniqueId()) == member;
    }

    private static Set<UUID> existingDestinationPlots(ServerSubLevelContainer target, Set<ServerSubLevel> group) {
        Set<UUID> before = new HashSet<>();
        for (ServerSubLevel member : group) {
            UUID id = member.getUniqueId();
            if (target.getSubLevel(id) != null) {
                before.add(id);
            }
        }
        return before;
    }

    private static void rollbackPlotsIfSourceIntact(ServerSubLevel root, Set<ServerSubLevel> group,
                                                     ServerSubLevelContainer source, ServerSubLevelContainer target,
                                                     Set<UUID> before, Map<UUID, EntityMove> entities) {
        if (group.stream().allMatch(member -> live(source, member)) && rollbackEntities(entities, root.getLevel())) {
            removeStagedPlots(target, before, group, true);
        }
    }

    private static void removeStagedPlots(ServerSubLevelContainer container, Set<UUID> before,
                                          Set<ServerSubLevel> group, boolean preserveSharedSlot) {
        Set<UUID> moving = existingGroupIds(group);
        for (var candidate : List.copyOf(container.getAllSubLevels()).reversed()) {
            if (candidate instanceof ServerSubLevel staged && !before.contains(staged.getUniqueId())
                    && moving.contains(staged.getUniqueId())) {
                remove(container, staged, preserveSharedSlot);
            }
        }
    }

    private static Set<UUID> existingGroupIds(Set<ServerSubLevel> group) {
        Set<UUID> ids = new HashSet<>();
        for (var member : group) {
            ids.add(member.getUniqueId());
        }
        return ids;
    }

    private static boolean supportsNativeRemoval(ServerSubLevel member) {
        if (dimensionalRemove == null) {
            try {
                dimensionalRemove = MethodHandles.publicLookup().unreflect(member.getClass()
                        .getMethod("dimensionalsable$markDimensionalRemove"))
                        .asType(MethodType.methodType(void.class, ServerSubLevel.class));
            } catch (ReflectiveOperationException missingMarker) {
                return false;
            }
        }
        return true;
    }

    private static boolean remove(ServerSubLevelContainer container, ServerSubLevel member, boolean preserveSharedSlot) {
        try {
            if (container.getSubLevel(member.getUniqueId()) == member) {
                if (preserveSharedSlot && supportsNativeRemoval(member)) {
                    dimensionalRemove.invokeExact(member);
                }
                container.removeSubLevel(member, SubLevelRemovalReason.REMOVED);
            }
            return true;
        } catch (Throwable exception) {
            if (exception instanceof Error error && !(error instanceof LinkageError)) {
                throw error;
            }
            LOGGER.error("Could not clean up Sable plot {}", member.getUniqueId(), exception);
            return false;
        }
    }

    private static boolean rollbackEntities(Map<UUID, EntityMove> entities, ServerLevel source) {
        boolean restored = true;
        for (EntityMove move : entities.values()) {
            move.current.stopRiding();
        }
        for (EntityMove move : entities.values()) {
            try {
                if (move.current.level() != source) {
                    move.transfer(source, move.sourcePosition, move.velocity);
                }
            } catch (RuntimeException exception) {
                restored = false;
                LOGGER.error("Could not return entity {} to its original dimension", move.original().getUUID(), exception);
            }
        }
        try {
            restoreRiding(entities);
        } catch (RuntimeException exception) {
            LOGGER.error("Could not restore every Sable passenger to its seat", exception);
        }
        return restored;
    }

    private static void restoreRiding(Map<UUID, EntityMove> entities) {
        List<EntityMove> retrySeats = new ArrayList<>();
        for (EntityMove move : entities.values()) {
            EntityMove vehicle = entities.get(move.vehicle);
            if (vehicle != null && move.current.level() == vehicle.current.level()
                    && move.current.getVehicle() != vehicle.current
                    && !move.current.startRiding(vehicle.current, true)) {
                if (!(move.current instanceof ServerPlayer)) {
                    throw new IllegalStateException("Could not restore passenger " + move.original().getUUID());
                }
                retrySeats.add(move);
            }
        }
        for (EntityMove player : retrySeats) {
            Entity seat = entities.get(player.vehicle).current;
            if (player.current.getVehicle() != seat && !player.current.startRiding(seat, true)) {
                throw new IllegalStateException("Could not restore seat for player " + player.original().getUUID());
            }
        }
    }

    private record PreparedPlot(SubLevelData data, Vector3d linear, Vector3d angular) {}

    static final class Rejected extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String reason;

        Rejected(String reason, String detail) {
            super(detail);
            this.reason = reason;
        }

        String reason() { return reason; }
    }

    public static final class DelegatedArrivals {
        private final ServerLevel target;
        private final Map<UUID, EntityMove> entities;
        private final boolean enteringSpace;

        private DelegatedArrivals(ServerLevel target, Map<UUID, EntityMove> entities, boolean enteringSpace) {
            this.target = target;
            this.entities = entities;
            this.enteringSpace = enteringSpace;
        }

        @SubscribeEvent
        public void onJoin(EntityJoinLevelEvent event) {
            if (event.getLevel() == target) {
                Entity entity = event.getEntity();
                EntityMove move = entities.get(entity.getUUID());
                if (move != null) {
                    move.current = entity;
                    if (enteringSpace) {
                        entity.setDeltaMovement(PhysicsArrivalMotion.limitPassenger(entity.getDeltaMovement()));
                    }
                    entity.resetFallDistance();
                    entity.hurtMarked = true;
                }
            }
        }
    }

    private static final class EntityMove {
        private final Entity original;
        private final Vec3 sourcePosition;
        private final Vec3 destination;
        private final Vec3 velocity;
        private final float yaw;
        private final float pitch;
        private final UUID vehicle;
        private Entity current;

        EntityMove(Entity entity, Vec3 destination) {
            this.original = entity;
            this.current = entity;
            this.sourcePosition = entity.position();
            this.destination = destination;
            this.velocity = entity.getDeltaMovement();
            this.yaw = entity.getYRot();
            this.pitch = entity.getXRot();
            this.vehicle = entity.getVehicle() == null ? null : entity.getVehicle().getUUID();
        }

        Entity original() { return original; }
        Vec3 destination() { return destination; }

        void transfer(ServerLevel level, Vec3 position, Vec3 motion) {
            Entity result = current.changeDimension(new DimensionTransition(level, position, motion, yaw, pitch,
                    DimensionTransition.DO_NOTHING));
            if (result == null || result.level() != level) {
                throw new IllegalStateException("Dimension transfer was refused for entity " + original.getUUID());
            }
            current = result;
            current.resetFallDistance();
            current.hurtMarked = true;
        }
    }
}
