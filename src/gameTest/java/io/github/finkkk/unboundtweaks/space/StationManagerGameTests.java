package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteFeedback;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeletePhase;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.RenewRequest;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Snapshot;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.StationRow;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class StationManagerGameTests {
    @GameTest(template = "empty")
    public static void stationTerminalItemAndRecipeAreRegistered(GameTestHelper test) {
        var item = BuiltInRegistries.ITEM.get(UnboundTweaks.id("station_terminal"));
        test.assertTrue(item == TweaksItems.STATION_TERMINAL.get(),
                "Station Terminal item must be registered under unboundtweaks:station_terminal");
        test.assertTrue(item.getDefaultMaxStackSize() == 1,
                "Station Terminal must stack to 1");

        var recipe = test.getLevel().getServer().getRecipeManager().byKey(UnboundTweaks.id("station_terminal"));
        test.assertTrue(recipe.isPresent(),
                "Station Terminal crafting recipe must be loaded by RecipeManager");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void stationSnapshotEnforcesEmitterPrivacyForNonMembersAndAllowsMembersAndOps(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var stations = OwnStations.of(server);
        UUID ownerId = UUID.randomUUID();
        UUID mateId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        GlobalPos emitterPos = GlobalPos.of(Level.OVERWORLD, new BlockPos(1234, 70, -5678));
        OwnStation sample = new OwnStation(
                "earth",
                7,
                ownerId,
                "Commander",
                1,
                Map.of("north", "observatory"),
                Optional.of(emitterPos),
                new Vec3(3200.5, 128.0, -1800.25),
                true,
                List.of(),
                1000L,
                List.of(),
                List.of(),
                List.of(new OwnStation.Mate(mateId, "Wingman")),
                "Orbital Hub",
                0
        );

        stations.put(sample);
        boolean originalLeaseEnabled = TweaksConfig.options().stationLeaseEnabled();
        try {
            var commands = server.getCommands();
            var console = server.createCommandSourceStack().withSuppressedOutput();
            commands.performPrefixedCommand(console, "unboundtweaks station lease enabled false");
            StationLeaseManager.onStationCreated(server, sample);
            test.assertTrue(!TweaksConfig.options().stationLeaseEnabled() && StationLeaseData.of(server).get(sample.id()) == null,
                    "A station created while leases are disabled must not receive a deadline");
            commands.performPrefixedCommand(console, "unboundtweaks station lease enabled true");
            long expiresAt = StationLeaseManager.expiresAtMillis(server, sample);
            test.assertTrue(expiresAt > System.currentTimeMillis(), "Enabling leases gives existing stations a fresh term");
            commands.performPrefixedCommand(console, "unboundtweaks station lease enabled false");
            test.assertTrue(StationLeaseManager.remainingMillis(server, sample) == -1
                            && StationLeaseData.of(server).get(sample.id()).expiresAtMillis() == expiresAt,
                    "Disabling leases hides the term and retains the deadline for existing records");
            TweaksConfig.setStationLeaseEnabled(originalLeaseEnabled);

            // 1. 普通陌生玩家：可见太空公开信息，但地面发射器必须彻底隐藏且坐标归零。
            Snapshot strangerSnap = StationManager.buildSnapshot(server, strangerId, false, true);
            StationRow strangerRow = findRow(strangerSnap, sample.id());
            test.assertTrue(strangerRow != null, "Non-member must still see the station's public listing");
            test.assertTrue(strangerRow.spaceX() == 3200 && strangerRow.spaceZ() == -1801,
                    "Public orbital coordinates must be visible to all players");
            test.assertTrue(!strangerRow.isMember() && !strangerRow.emitterVisible() && !strangerRow.hasEmitter(),
                    "Ground emitter must be hidden from non-members");
            test.assertTrue(strangerRow.emitterX() == 0 && strangerRow.emitterY() == 0 && strangerRow.emitterZ() == 0,
                    "Hidden emitter coordinates must be zeroed out");

            // 校验网络编解码往返无损且不会解出额外信息。
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            Snapshot.STREAM_CODEC.encode(buf, strangerSnap);
            Snapshot decodedStranger = Snapshot.STREAM_CODEC.decode(buf);
            test.assertTrue(decodedStranger.equals(strangerSnap),
                    "Station snapshot StreamCodec must round-trip losslessly for redacted rows");

            // 2. 站主本人：可见完整发射器坐标。
            Snapshot ownerSnap = StationManager.buildSnapshot(server, ownerId, false, true);
            StationRow ownerRow = findRow(ownerSnap, sample.id());
            test.assertTrue(ownerRow != null && ownerRow.isOwner() && ownerRow.isMember(),
                    "Owner must be flagged as owner and member");
            test.assertTrue(ownerRow.emitterVisible() && ownerRow.hasEmitter()
                            && ownerRow.emitterX() == 1234 && ownerRow.emitterY() == 70 && ownerRow.emitterZ() == -5678,
                    "Owner must see exact ground emitter coordinates");

            // 3. 团队成员：同样可见完整发射器坐标。
            Snapshot mateSnap = StationManager.buildSnapshot(server, mateId, false, true);
            StationRow mateRow = findRow(mateSnap, sample.id());
            test.assertTrue(mateRow != null && !mateRow.isOwner() && mateRow.isMember(),
                    "Trusted mate must be flagged as member but not owner");
            test.assertTrue(mateRow.emitterVisible() && mateRow.hasEmitter() && mateRow.emitterX() == 1234,
                    "Trusted mate must see ground emitter coordinates");

            // 4. 非成员 OP：可见全部信息（含地面发射器坐标）且网络编解码往返一致。
            Snapshot opSnap = StationManager.buildSnapshot(server, strangerId, true, true);
            StationRow opRow = findRow(opSnap, sample.id());
            test.assertTrue(opRow != null && opSnap.viewerIsOp() && !opRow.isMember(),
                    "OP viewing another player's station must be flagged as OP non-member");
            test.assertTrue(opRow.emitterVisible() && opRow.hasEmitter()
                            && opRow.emitterX() == 1234 && opRow.emitterY() == 70 && opRow.emitterZ() == -5678,
                    "OP must see exact ground emitter coordinates for any station");

            FriendlyByteBuf opBuf = new FriendlyByteBuf(Unpooled.buffer());
            Snapshot.STREAM_CODEC.encode(opBuf, opSnap);
            Snapshot decodedOp = Snapshot.STREAM_CODEC.decode(opBuf);
            test.assertTrue(decodedOp.equals(opSnap),
                    "Station snapshot StreamCodec must round-trip losslessly for OP rows");
        } finally {
            TweaksConfig.setStationLeaseEnabled(originalLeaseEnabled);
            StationLeaseData.of(server).remove(sample.id());
            stations.remove(sample.id());
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void remoteStationDeletePacketsValidationAndCommandsWork(GameTestHelper test) {
        var server = test.getLevel().getServer();

        // 1. DeleteRequest / DeleteFeedback 编解码往返无损（含 forceWarnings 与 WARNINGS 阶段）。
        DeleteRequest req = new DeleteRequest("earth_3", true);
        FriendlyByteBuf reqBuf = new FriendlyByteBuf(Unpooled.buffer());
        DeleteRequest.STREAM_CODEC.encode(reqBuf, req);
        DeleteRequest decodedReq = DeleteRequest.STREAM_CODEC.decode(reqBuf);
        test.assertTrue(decodedReq.equals(req) && decodedReq.forceWarnings(),
                "DeleteRequest StreamCodec must round-trip stationId and forceWarnings losslessly");

        DeleteFeedback feedback = new DeleteFeedback(
                "earth_3",
                DeletePhase.WARNINGS,
                Component.translatable("unboundtweaks.station_delete.warnings_header", "Orbital Hub", "earth_3", 2),
                List.of(
                        Component.translatable("station.unbound.own.dismantle.missing", "Barrel x10"),
                        Component.translatable("station.unbound.own.dismantle.foreign", 87, "Oak Log x71")
                )
        );
        RegistryFriendlyByteBuf fbBuf = new RegistryFriendlyByteBuf(
                Unpooled.buffer(), server.registryAccess(), ConnectionType.NEOFORGE);
        DeleteFeedback.STREAM_CODEC.encode(fbBuf, feedback);
        DeleteFeedback decodedFb = DeleteFeedback.STREAM_CODEC.decode(fbBuf);
        test.assertTrue(decodedFb.stationId().equals(feedback.stationId())
                        && decodedFb.phase() == DeletePhase.WARNINGS
                        && decodedFb.reasons().size() == 2,
                "DeleteFeedback StreamCodec must round-trip stationId, phase and warning reasons");

        // 2. 尚未建造完成的空间站必须被即时校验拦截并汇报 Unbound 原生施工阻碍原因。
        OwnStation buildingStation = new OwnStation(
                "earth",
                8,
                UUID.randomUUID(),
                "Builder",
                0,
                Map.of(),
                Optional.empty(),
                new Vec3(1000.5, 128.0, 1000.5),
                false,
                List.of("core"),
                1000L,
                List.of(),
                List.of(),
                List.of(),
                "Under Construction",
                0
        );
        List<Component> immediateBlocks = StationDeleter.collectImmediateBlocks(buildingStation);
        test.assertTrue(!immediateBlocks.isEmpty(),
                "Unbuilt / pending station must be blocked before chunk loading");

        // 3. 校验 OP 指令树已挂载 /unboundtweaks station delete 与 list。
        var root = server.getCommands().getDispatcher().getRoot().getChild("unboundtweaks");
        test.assertTrue(root != null && root.getChild("station") != null
                        && root.getChild("station").getChild("delete") != null
                        && root.getChild("station").getChild("list") != null,
                "/unboundtweaks station list & delete commands must be registered");

        // 4. 不存在的空间站 ID 必须直接报错且不残留任务。
        final boolean[] failedCalled = {false};
        StationDeleter.requestDelete(server, "nonexistent_station_999", null, "TestConsole",
                new StationDeleter.DeleteListener() {
                    @Override
                    public void onStarted(String stationId, Component stationName) {}

                    @Override
                    public void onWarnings(String stationId, Component stationName, List<Component> warnings) {}

                    @Override
                    public void onBlocked(String stationId, Component stationName, List<Component> reasons) {}

                    @Override
                    public void onSucceeded(String stationId, Component stationName) {}

                    @Override
                    public void onFailed(String stationId, Component reason) {
                        failedCalled[0] = true;
                    }
                });
        test.assertTrue(failedCalled[0] && !StationDeleter.isDeleting(server, "nonexistent_station_999"),
                "Deleting an unknown station ID must fail immediately without leaking an active job");

        // 5. 校验空间站续期许可物品、RenewRequest 编解码、续期指令树与租期 SavedData / 预警阶梯。
        var permitItem = BuiltInRegistries.ITEM.get(UnboundTweaks.id("station_lease_permit"));
        test.assertTrue(permitItem == TweaksItems.STATION_LEASE_PERMIT.get(),
                "Station Lease Permit item must be registered under unboundtweaks:station_lease_permit");
        test.assertTrue(permitItem.getDefaultMaxStackSize() == 16,
                "Station Lease Permit must stack to 16");

        RenewRequest renewReq = new RenewRequest("earth_3");
        FriendlyByteBuf renewBuf = new FriendlyByteBuf(Unpooled.buffer());
        RenewRequest.STREAM_CODEC.encode(renewBuf, renewReq);
        RenewRequest decodedRenew = RenewRequest.STREAM_CODEC.decode(renewBuf);
        test.assertTrue(decodedRenew.equals(renewReq),
                "RenewRequest StreamCodec must round-trip stationId losslessly");

        test.assertTrue(root.getChild("station").getChild("lease") != null
                        && root.getChild("station").getChild("lease").getChild("config") != null
                        && root.getChild("station").getChild("lease").getChild("add") != null
                        && root.getChild("station").getChild("lease").getChild("set") != null,
                "/unboundtweaks station lease commands must be registered");

        test.assertTrue(StationLeaseManager.computeWarnStage(100L * StationLeaseManager.MILLIS_PER_HOUR) == 0,
                "100h remaining must be in safe warnStage 0");
        test.assertTrue(StationLeaseManager.computeWarnStage(20L * StationLeaseManager.MILLIS_PER_HOUR)
                        > StationLeaseManager.computeWarnStage(48L * StationLeaseManager.MILLIS_PER_HOUR),
                "Lower remaining time must produce a higher warnStage");

        StationLeaseData leaseData = StationLeaseData.of(server);
        UUID offlinePlayer = UUID.randomUUID();
        leaseData.put("test_lease_station", System.currentTimeMillis() + 3_600_000L, 1);
        leaseData.addOfflineNotice(offlinePlayer, "test_lease_station", "Test Station", System.currentTimeMillis());
        try {
            test.assertTrue(leaseData.get("test_lease_station") != null,
                    "StationLeaseData must store lease entries");
            var drained = leaseData.drainOfflineNotices(offlinePlayer);
            test.assertTrue(drained.size() == 1 && drained.getFirst().stationId().equals("test_lease_station"),
                    "StationLeaseData must deliver and drain offline expiry notices");
            test.assertTrue(leaseData.drainOfflineNotices(offlinePlayer).isEmpty(),
                    "Offline notices must be cleared after draining");
        } finally {
            leaseData.remove("test_lease_station");
        }

        // 校验租期配置动态调整指令与默认值，以及全服单玩家限建 1 座空间站开关。
        boolean origEnabled = TweaksConfig.options().stationLeaseEnabled();
        int origDefault = TweaksConfig.options().stationDefaultLeaseHours();
        int origExtend = TweaksConfig.options().stationLeaseExtendHours();
        int origMax = TweaksConfig.options().stationMaxLeaseHours();
        boolean origOneLimit = TweaksConfig.options().limitOneStationPerPlayer();
        UUID regularOwner = UUID.randomUUID();
        OwnStation ownedSample = new OwnStation(
                "mars",
                2,
                regularOwner,
                "RegularPlayer",
                0,
                Map.of(),
                Optional.empty(),
                new Vec3(2200.5, 128.0, 2200.5),
                true,
                List.of(),
                1000L,
                List.of(),
                List.of(),
                List.of(),
                "Mars Outpost",
                0
        );
        OwnStations.of(server).put(ownedSample);
        try {
            TweaksConfig.setStationDefaultLeaseHours(96);
            TweaksConfig.setStationLeaseExtendHours(48);
            TweaksConfig.setStationMaxLeaseHours(240);
            test.assertTrue(TweaksConfig.options().stationDefaultLeaseHours() == 96
                            && TweaksConfig.options().stationLeaseExtendHours() == 48
                            && TweaksConfig.options().stationMaxLeaseHours() == 240,
                    "Station lease config setters must update active options immediately");

            test.assertTrue(root.getChild("station").getChild("limit") != null,
                    "/unboundtweaks station limit command must be registered");

            TweaksConfig.setLimitOneStationPerPlayer(true);
            test.assertTrue(!StationManager.canReserveAnotherStation(server, regularOwner),
                    "Non-OP player owning 1 station on Mars must be blocked from owning another anywhere");

            TweaksConfig.setLimitOneStationPerPlayer(false);
            test.assertTrue(StationManager.canReserveAnotherStation(server, regularOwner),
                    "Disabling limitOneStationPerPlayer must lift the 1-station global cap");

            // 校验固定正方体建造边界计算（不随层数变动）、BoundsSync/BoundaryFlash 编解码与指令树。
            test.assertTrue(root.getChild("station").getChild("bounds") != null
                            && root.getChild("station").getChild("bounds").getChild("radius") != null
                            && root.getChild("station").getChild("bounds").getChild("tierDown") == null,
                    "/unboundtweaks station bounds radius must be registered and tierDown must be removed");

            StationBuildGuard.BoundsSync sync = new StationBuildGuard.BoundsSync(true, 48);
            FriendlyByteBuf syncBuf = new FriendlyByteBuf(Unpooled.buffer());
            StationBuildGuard.BoundsSync.STREAM_CODEC.encode(syncBuf, sync);
            StationBuildGuard.BoundsSync decodedSync = StationBuildGuard.BoundsSync.STREAM_CODEC.decode(syncBuf);
            test.assertTrue(decodedSync.equals(sync),
                    "BoundsSync StreamCodec must round-trip losslessly");

            StationBuildGuard.BoundaryFlash flash = new StationBuildGuard.BoundaryFlash("mars_2", new BlockPos(10, 64, -20));
            FriendlyByteBuf flashBuf = new FriendlyByteBuf(Unpooled.buffer());
            StationBuildGuard.BoundaryFlash.STREAM_CODEC.encode(flashBuf, flash);
            StationBuildGuard.BoundaryFlash decodedFlash = StationBuildGuard.BoundaryFlash.STREAM_CODEC.decode(flashBuf);
            test.assertTrue(decodedFlash.equals(flash),
                    "BoundaryFlash StreamCodec must round-trip losslessly");

            var baseCube = StationBuildGuard.computeAllowedBox(test.getLevel(), ownedSample, 48);
            test.assertTrue(baseCube.getXsize() == 96.0 && baseCube.getZsize() == 96.0 && baseCube.getYsize() == 96.0,
                    "Station with radius 48 must form an exact fixed 96x96x96 cube");

            OwnStation tieredStation = new OwnStation(
                    "mars", 3, regularOwner, "RegularPlayer", 3, Map.of(), Optional.empty(),
                    new Vec3(2200.5, 128.0, 2200.5), true, List.of(), 1000L, List.of(), List.of(), List.of(),
                    "Mars Tower", 0
            );
            var tieredBox = StationBuildGuard.computeAllowedBox(test.getLevel(), tieredStation, 48);
            test.assertTrue(tieredBox.equals(baseCube),
                    "Station level upgrades must not alter the fixed build cube size");
            test.assertTrue(StationBuildGuard.isBlockInside(baseCube, BlockPos.containing(ownedSample.center())),
                    "Station center must always lie inside its allowed build cube");
            test.assertTrue(!StationBuildGuard.isBlockInside(baseCube,
                            new BlockPos((int) Math.ceil(baseCube.maxX) + 1, (int) baseCube.minY, (int) baseCube.minZ)),
                    "Positions beyond allowed build cube must be rejected");
        } finally {
            OwnStations.of(server).remove(ownedSample.id());
            TweaksConfig.setStationLeaseEnabled(origEnabled);
            TweaksConfig.setStationDefaultLeaseHours(origDefault);
            TweaksConfig.setStationLeaseExtendHours(origExtend);
            TweaksConfig.setStationMaxLeaseHours(origMax);
            TweaksConfig.setLimitOneStationPerPlayer(origOneLimit);
        }

        test.succeed();
    }

    private static StationRow findRow(Snapshot snapshot, String stationId) {
        for (StationRow row : snapshot.stations()) {
            if (row.stationId().equals(stationId)) {
                return row;
            }
        }
        return null;
    }
}
