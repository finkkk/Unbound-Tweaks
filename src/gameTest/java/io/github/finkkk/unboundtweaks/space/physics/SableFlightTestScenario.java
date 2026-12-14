package io.github.finkkk.unboundtweaks.space.physics;

import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.util.List;
import java.util.UUID;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.ShipTravel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.joml.Vector3d;

final class SableFlightTestScenario {
    private SableFlightTestScenario() {}

    static void roundTrip(GameTestHelper test) {
        var nether = test.getLevel().getServer().getLevel(Level.NETHER);
        roundTrip(test, 72, new UnboundPhysicsRoutes.Route(nether, new Vec3(8.5, 300, 8.5), SpaceMap.EARTH, false));
    }

    static void roundTripAboveTargetCeiling(GameTestHelper test) {
        var level = test.getLevel();
        var above = new Vec3(0, ShipTravel.exitHeight(level) + 50_000, 0);
        var route = UnboundPhysicsRoutes.departure(level, above.x, above.z);
        if (level.getServer().getLevel(SpaceMap.SOLAR_SYSTEM) != null) {
            test.assertTrue(route != null && route.target().dimension().equals(SpaceMap.SOLAR_SYSTEM)
                    && route.target().getMaxBuildHeight() == 192, "Use the real Unbound solar-system height from the game");
            test.assertTrue(route.arrival().y == route.target().getMaxBuildHeight() - 16,
                    "Clamp a polar launch to the solar-system arrival ceiling regardless of departure altitude");
            test.assertTrue(route.arrival().distanceTo(SpaceMap.EARTH.center()) > SpaceMap.EARTH.entry(),
                    "Clamping the arrival must keep the ship outside Earth's reentry boundary");
        } else {
            var nether = level.getServer().getLevel(Level.NETHER);
            route = new UnboundPhysicsRoutes.Route(nether, new Vec3(200.5, 300, 8.5), SpaceMap.EARTH, false);
        }
        roundTrip(test, 288, route);
    }

    private static void roundTrip(GameTestHelper test, int assemblyHeight, UnboundPhysicsRoutes.Route departure) {
        ServerLevel source = test.getLevel();
        ServerLevel target = departure.target();
        test.assertTrue(target != null && source.getMinSection() != target.getMinSection(),
                "Round trip should use dimensions with different section origins");
        BlockPos block = test.absolutePos(BlockPos.ZERO).atY(assemblyHeight);
        BlockPos chest = block.above();
        source.setBlockAndUpdate(block, Blocks.IRON_BLOCK.defaultBlockState());
        source.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        var blocks = List.of(block, chest);
        var craft = SubLevelAssemblyHelper.assembleBlocks(source, block, blocks, BoundingBox3i.from(blocks));
        var bounds = craft.getPlot().getBoundingBox();
        var localBlock = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());
        var landingChunk = new ChunkPos(BlockPos.containing(departure.arrival()));
        target.getChunk(landingChunk.x, landingChunk.z);
        boolean forced = target.setChunkForced(landingChunk.x, landingChunk.z, true);
        var reentry = new UnboundPhysicsRoutes.Route(source, Vec3.atCenterOf(block), SpaceMap.EARTH, true);
        test.runAfterDelay(20, () -> depart(test, source, target, craft, localBlock, departure, reentry, landingChunk, forced));
    }

    private static void depart(GameTestHelper test, ServerLevel source, ServerLevel target, ServerSubLevel craft,
                               BlockPos localBlock, UnboundPhysicsRoutes.Route departure, UnboundPhysicsRoutes.Route reentry,
                               ChunkPos landingChunk, boolean forced) {
        UUID id = craft.getUniqueId();
        var sourceContainer = SubLevelContainer.getContainer(source);
        var targetContainer = SubLevelContainer.getContainer(target);
        boolean original = TweaksConfig.physicsSpaceflight().enabled();
        boolean scheduled = false;
        var vehicle = EntityType.BOAT.create(source);
        var passenger = EntityType.PIG.create(source);
        var tracker = new ArrivalTracker(target, vehicle.getUUID(), passenger.getUUID());
        try {
            var quota = QuotaFixture.register(source.getServer(), id);
            var assembledChest = source.getBlockEntity(localBlock.above());
            test.assertTrue(assembledChest instanceof ChestBlockEntity, "Assembly should place the chest on the source plot");
            ((ChestBlockEntity) assembledChest).setItem(0, new ItemStack(Items.DIAMOND, 3));
            var wiring = WireFixture.connect(test, source, localBlock);
            assertCargo(test, source, localBlock, "before departure");
            Vec3 aboard = craft.logicalPose().transformPosition(Vec3.atCenterOf(localBlock));
            Vec3 boarding = aboard.add(64, 0, 0);
            source.getChunk(BlockPos.containing(boarding));
            vehicle.setPos(boarding);
            passenger.setPos(boarding);
            test.assertTrue(source.addFreshEntity(vehicle) && source.addFreshEntity(passenger)
                    && passenger.startRiding(vehicle, true), "The source craft should carry a riding pair");
            vehicle.setPos(aboard);
            passenger.setPos(aboard);
            test.assertTrue(source.getEntities(null, craft.boundingBox().toMojang().inflate(1)).contains(vehicle),
                    "The rider's vehicle must be discoverable on the source craft");
            TweaksConfig.setPhysicsSpaceflightEnabled(false);
            test.assertTrue(SableDimensionWarper.warp(craft, SableDimensionWarper.connectedGroup(craft), departure, List.of()) == 0,
                    "The commit guard should block departure");
            test.assertTrue(sourceContainer.getSubLevel(id) == craft && targetContainer.getSubLevel(id) == null,
                    "Disabling the switch must leave the source plot intact");
            wiring.assertLocation(test, source, localBlock, true);
            TweaksConfig.setPhysicsSpaceflightEnabled(true);
            int shift = SableDimensionWarper.preflight(sourceContainer, targetContainer, target,
                    SableDimensionWarper.connectedGroup(craft));
            if (localBlock.getY() >= target.getMaxBuildHeight()) {
                test.assertTrue(shift < 0 && shift % 16 == 0, "A high-assembled hull must be shifted by whole sections");
            } else {
                test.assertTrue(shift == 0, "An already fitting hull must keep its storage coordinates");
            }
            BlockPos destinationBlock = localBlock.offset(0, shift, 0);
            Vec3 anchor = craft.logicalPose().transformPosition(Vec3.atCenterOf(localBlock))
                    .add(departure.arrival()).subtract(craft.logicalPose().position().x(), craft.logicalPose().position().y(),
                            craft.logicalPose().position().z());
            var rigidBody = RigidBodyHandle.of(craft);
            rigidBody.addLinearAndAngularVelocity(new Vector3d(0, 50_000, 0), new Vector3d());
            test.assertTrue(rigidBody.getLinearVelocity().length() > PhysicsArrivalMotion.MAX_ORBIT_SPEED,
                    "The test must apply overspeed before transfer");
            vehicle.setDeltaMovement(0, 1000, 0);
            NeoForge.EVENT_BUS.register(tracker);
            test.assertTrue(SableDimensionWarper.warp(craft, SableDimensionWarper.connectedGroup(craft), departure, List.of()) == 1,
                    "The enabled engine should move the plot");
            var moved = (ServerSubLevel) targetContainer.getSubLevel(id);
            test.assertTrue(moved != null && sourceContainer.getSubLevel(id) == null, "Only the destination should own the moved plot");
            test.assertTrue(RigidBodyHandle.of(moved).getLinearVelocity().length() <= PhysicsArrivalMotion.MAX_ORBIT_SPEED + 0.01,
                    "The destination rigid body must not inherit extreme departure speed");
            quota.assertLocation(test, id, target);
            assertCargo(test, target, destinationBlock, "after departure");
            wiring.assertLocation(test, source, localBlock, false);
            wiring.assertLocation(test, target, destinationBlock, true);
            test.assertTrue(moved.logicalPose().transformPosition(Vec3.atCenterOf(destinationBlock)).distanceTo(anchor) < 0.01,
                    "Rebasing storage height must preserve the hull's world-space placement");
            var movedPassenger = tracker.passenger;
            var movedVehicle = tracker.vehicle;
            test.assertTrue(movedPassenger != null && movedVehicle != null && movedPassenger.getVehicle() == movedVehicle,
                    "The passenger should keep riding its vehicle in the destination dimension (passenger "
                            + movedPassenger + ", vehicle " + movedVehicle + ")");
            test.assertTrue(movedVehicle.position().distanceTo(departure.arrival()) < 4,
                    "The vehicle should arrive with the hull");
            test.assertTrue(movedVehicle.getDeltaMovement().length() <= PhysicsArrivalMotion.MAX_PASSENGER_SPEED + 0.01,
                    "Carried vehicles must not retain extreme departure motion either");
            test.runAfterDelay(101, () -> finish(test, source, target, id, destinationBlock, reentry, landingChunk, forced, quota, wiring));
            scheduled = true;
        } finally {
            NeoForge.EVENT_BUS.unregister(tracker);
            if (tracker.passenger != null) {
                tracker.passenger.discard();
            }
            if (tracker.vehicle != null) {
                tracker.vehicle.discard();
            }
            for (var level : List.of(source, target)) {
                for (UUID entityId : List.of(passenger.getUUID(), vehicle.getUUID())) {
                    var entity = level.getEntity(entityId);
                    if (entity != null) {
                        entity.discard();
                    }
                }
            }
            TweaksConfig.setPhysicsSpaceflightEnabled(original);
            if (!scheduled) {
                cleanup(source, target, id, landingChunk, forced);
            }
        }
    }

    public static final class ArrivalTracker {
        private final ServerLevel target;
        private final UUID vehicleId;
        private final UUID passengerId;
        private Entity vehicle;
        private Entity passenger;

        ArrivalTracker(ServerLevel target, UUID vehicleId, UUID passengerId) {
            this.target = target;
            this.vehicleId = vehicleId;
            this.passengerId = passengerId;
        }

        @SubscribeEvent
        public void onJoin(EntityJoinLevelEvent event) {
            if (event.getLevel() != target) {
                return;
            }
            Entity entity = event.getEntity();
            if (entity.getUUID().equals(vehicleId)) {
                vehicle = entity;
            } else if (entity.getUUID().equals(passengerId)) {
                passenger = entity;
            }
        }
    }

    private static void finish(GameTestHelper test, ServerLevel source, ServerLevel target, UUID id, BlockPos localBlock,
                               UnboundPhysicsRoutes.Route reentry, ChunkPos landingChunk, boolean forced, QuotaFixture quota,
                               WireFixture wiring) {
        var sourceContainer = SubLevelContainer.getContainer(source);
        var targetContainer = SubLevelContainer.getContainer(target);
        boolean original = TweaksConfig.physicsSpaceflight().enabled();
        try {
            var moved = (ServerSubLevel) targetContainer.getSubLevel(id);
            test.assertTrue(moved != null, "The destination plot should stay live through the cooldown");
            assertCargo(test, target, localBlock, "after cooldown");
            wiring.assertLocation(test, target, localBlock, true);
            TweaksConfig.setPhysicsSpaceflightEnabled(false);
            test.assertTrue(SableDimensionWarper.warp(moved, SableDimensionWarper.connectedGroup(moved), reentry, List.of()) == 0,
                    "The commit guard should also block reentry");
            TweaksConfig.setPhysicsSpaceflightEnabled(true);
            test.assertTrue(SableDimensionWarper.warp(moved, SableDimensionWarper.connectedGroup(moved), reentry, List.of()) == 1,
                    "The enabled engine should allow the return trip");
            test.assertTrue(sourceContainer.getSubLevel(id) != null && targetContainer.getSubLevel(id) == null,
                    "Returning should restore sole ownership to the source dimension");
            assertCargo(test, source, localBlock, "after reentry");
            wiring.assertLocation(test, target, localBlock, false);
            wiring.assertLocation(test, source, localBlock, true);
            quota.assertLocation(test, id, source);
            test.succeed();
        } finally {
            TweaksConfig.setPhysicsSpaceflightEnabled(original);
            cleanup(source, target, id, landingChunk, forced);
        }
    }

    private record WireFixture(Class<?> managerType) {
        private static final String CHANNEL = "flight_test";
        private static final Direction SIDE = Direction.NORTH;

        static WireFixture connect(GameTestHelper test, ServerLevel level, BlockPos pos) {
            if (!ModList.get().isLoaded("drivebywire")) {
                return new WireFixture(null);
            }
            try {
                var manager = Class.forName("edn.stratodonut.drivebywire.wire.WireNetworkManager");
                var result = manager.getMethod("createConnection", Level.class, BlockPos.class, BlockPos.class, Direction.class, String.class)
                        .invoke(null, level, pos, pos.above(), SIDE, CHANNEL);
                test.assertTrue((boolean) result.getClass().getMethod("isSuccess").invoke(result), "Create the source wire");
                var tag = new CompoundTag();
                tag.putLong("DriveByWireHub", pos.asLong());
                tag.putLong("Hub", pos.asLong());
                var item = new ItemStack(Items.STICK);
                item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                ((ChestBlockEntity) level.getBlockEntity(pos.above())).setItem(1, item);
                return new WireFixture(manager);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(exception);
            }
        }

        void assertLocation(GameTestHelper test, ServerLevel level, BlockPos pos, boolean present) {
            if (managerType == null) {
                return;
            }
            try {
                boolean connected = (boolean) managerType.getMethod("hasConnection", Level.class, BlockPos.class,
                        BlockPos.class, Direction.class, String.class).invoke(null, level, pos, pos.above(), SIDE, CHANNEL);
                test.assertTrue(connected == present, "Wire at " + pos + " in " + level.dimension().location() + " should exist=" + present);
                if (present) {
                    Object manager = managerType.getMethod("get", Level.class).invoke(null, level);
                    managerType.getMethod("trySetSignalAt", Level.class, BlockPos.class, String.class, int.class)
                            .invoke(null, level, pos, CHANNEL, 12);
                    Object signal = managerType.getMethod("getSignalAt", BlockPos.class, Direction.class).invoke(manager, pos.above(), SIDE);
                    test.assertTrue(signal.equals(12), "Signal must reach the restored channel and face");
                    var cargo = (ChestBlockEntity) level.getBlockEntity(pos.above());
                    var data = cargo.getItem(1).getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                    test.assertTrue(data.getLong("DriveByWireHub") == pos.asLong() && data.getLong("Hub") == pos.asLong(),
                            "Both stored hub coordinates must follow the plot");
                }
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }

    private record QuotaFixture(Object data, UUID owner) {
        static QuotaFixture register(MinecraftServer server, UUID structure) {
            if (!ModList.get().isLoaded("sable_quota")) {
                return new QuotaFixture(null, null);
            }
            try {
                Class<?> type = Class.forName("com.finkkk.sable_quota.quota.QuotaSavedData");
                Object data = type.getMethod("get", MinecraftServer.class).invoke(null, server);
                UUID owner = UUID.randomUUID();
                if (!(boolean) type.getMethod("addStructure", UUID.class, UUID.class).invoke(data, structure, owner)) {
                    throw new IllegalStateException("The test ship must have a newly registered Sable Quota owner");
                }
                return new QuotaFixture(data, owner);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(exception);
            }
        }

        void assertLocation(GameTestHelper test, UUID structure, ServerLevel level) {
            if (data == null) {
                return;
            }
            try {
                Class<?> type = data.getClass();
                var owned = (List<?>) type.getMethod("getStructuresOwnedBy", UUID.class).invoke(data, owner);
                test.assertTrue(owned.equals(List.of(structure)), "The quota terminal's owner index should retain exactly one entry");
                Object location = type.getMethod("getStructureLocation", UUID.class).invoke(data, structure);
                test.assertTrue(location != null && level.dimension().location().equals(location.getClass().getMethod("dimension").invoke(location)),
                        "The quota terminal should remember the ship's new dimension");
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }

    private static void cleanup(ServerLevel source, ServerLevel target, UUID id, ChunkPos landingChunk, boolean forced) {
        for (var level : List.of(source, target)) {
            var container = SubLevelContainer.getContainer(level);
            var remaining = container.getSubLevel(id);
            if (remaining != null) {
                container.removeSubLevel(remaining, SubLevelRemovalReason.REMOVED);
            }
        }
        if (forced) {
            target.setChunkForced(landingChunk.x, landingChunk.z, false);
        }
    }

    private static void assertCargo(GameTestHelper test, ServerLevel level, BlockPos block, String phase) {
        test.assertTrue(level.getBlockState(block).is(Blocks.IRON_BLOCK), "The hull block must keep its absolute plot Y " + phase);
        var chest = level.getBlockEntity(block.above());
        test.assertTrue(chest instanceof ChestBlockEntity inventory && inventory.getItem(0).is(Items.DIAMOND)
                        && inventory.getItem(0).getCount() == 3,
                "The chest and its inventory must survive " + phase + " (block "
                        + level.getBlockState(block.above()) + ", entity " + chest + ")");
    }
}
