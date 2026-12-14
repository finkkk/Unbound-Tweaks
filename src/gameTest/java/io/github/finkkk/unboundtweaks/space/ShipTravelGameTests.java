package io.github.finkkk.unboundtweaks.space;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class ShipTravelGameTests {
    @GameTest(template = "empty")
    public static void shipScuttlerItemAndPermissionCommandWork(GameTestHelper test) {
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                io.github.finkkk.unboundtweaks.UnboundTweaks.id("ship_scuttler"));
        test.assertTrue(item == io.github.finkkk.unboundtweaks.item.TweaksItems.SHIP_SCUTTLER.get(),
                "Ship Scuttler item must be registered under unboundtweaks:ship_scuttler");
        test.assertTrue(item.getDefaultMaxStackSize() == 1, "Ship Scuttler must stack to 1");

        var server = test.getLevel().getServer();
        var console = server.createCommandSourceStack().withSuppressedOutput();
        var commands = server.getCommands();
        var original = io.github.finkkk.unboundtweaks.TweaksConfig.options().shipScuttlerPermission();
        try {
            commands.performPrefixedCommand(console, "unboundtweaks scuttler permission all");
            test.assertTrue(io.github.finkkk.unboundtweaks.TweaksConfig.options().shipScuttlerPermission()
                            == io.github.finkkk.unboundtweaks.TweaksConfig.ShipScuttlerPermission.ALL,
                    "Console command must switch permission to ALL dynamically");
            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks scuttler permission op");
            test.assertTrue(io.github.finkkk.unboundtweaks.TweaksConfig.options().shipScuttlerPermission()
                            == io.github.finkkk.unboundtweaks.TweaksConfig.ShipScuttlerPermission.ALL,
                    "Unauthorized source must not alter Ship Scuttler permission");
            commands.performPrefixedCommand(console, "unboundtweaks scuttler permission op");
            test.assertTrue(io.github.finkkk.unboundtweaks.TweaksConfig.options().shipScuttlerPermission()
                            == io.github.finkkk.unboundtweaks.TweaksConfig.ShipScuttlerPermission.OP,
                    "Console command must switch permission back to OP dynamically");
            test.succeed();
        } finally {
            io.github.finkkk.unboundtweaks.TweaksConfig.setShipScuttlerPermission(original);
        }
    }

    @GameTest(template = "empty")
    public static void shipScuttlerBeaconConfirmationStateMachine(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var playerId = java.util.UUID.randomUUID();
        var shipA = java.util.UUID.randomUUID();
        var shipB = java.util.UUID.randomUUID();
        long t0 = 10_000_000_000L;

        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipA, t0) == ShipScuttler.ConfirmState.NEEDS_CONFIRM,
                "First right-click on beacon-bound ship must require confirmation");
        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipA, t0 + 50_000_000L) == ShipScuttler.ConfirmState.DEBOUNCED,
                "Immediate duplicate click within debounce window must not auto-confirm");
        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipB, t0 + 1_000_000_000L) == ShipScuttler.ConfirmState.NEEDS_CONFIRM,
                "Switching to a different ship must restart confirmation");
        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipB, t0 + 2_000_000_000L) == ShipScuttler.ConfirmState.CONFIRMED,
                "Second right-click on same ship within confirm window must confirm");
        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipB, t0 + 3_000_000_000L) == ShipScuttler.ConfirmState.NEEDS_CONFIRM,
                "Confirmation state must clear after confirmation");
        test.assertTrue(ShipScuttler.evaluateConfirm(server, playerId, shipB, t0 + 3_000_000_000L + ShipScuttler.CONFIRM_WINDOW_NANOS + 1L)
                        == ShipScuttler.ConfirmState.NEEDS_CONFIRM,
                "Expired confirmation window must require a fresh prompt");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void shipScuttlerMarksBeaconAndForgetsShipRecords(GameTestHelper test) {
        var level = test.getLevel();
        var server = level.getServer();
        var shipType = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(
                io.github.finkkk.unboundtweaks.UnboundTweaks.unboundId("ship"));
        var entity = shipType.create(level);
        test.assertTrue(entity instanceof me.moltea.unbound.space.ShipEntity,
                "Should create an Unbound ShipEntity in test level");
        var ship = (me.moltea.unbound.space.ShipEntity) entity;
        var pos = test.absolutePos(new net.minecraft.core.BlockPos(0, 2, 0));
        ship.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        test.assertTrue(level.addFreshEntity(ship), "Ship should enter test level");

        test.assertTrue(!ship.getPersistentData().getBoolean(ShipScuttler.BEACON_BOUND_TAG),
                "Fresh ship should not have beacon-bound marker");
        ShipScuttler.markBeaconBound(ship);
        test.assertTrue(ship.getPersistentData().getBoolean(ShipScuttler.BEACON_BOUND_TAG),
                "Beacon-bound marker must be stored in persistent data");

        me.moltea.unbound.space.ship.ShipRecords.update(ship, true);
        test.assertTrue(me.moltea.unbound.space.ship.ShipRecords.of(server).get(ship.getUUID()) != null,
                "ShipRecords should track the ship before scuttling");
        ship.ejectPassengers();
        ship.discard();
        me.moltea.unbound.space.ship.ShipRecords.forget(server, ship.getUUID());
        test.assertTrue(ship.isRemoved(), "Ship must be removed after scuttling");
        test.assertTrue(me.moltea.unbound.space.ship.ShipRecords.of(server).get(ship.getUUID()) == null,
                "ShipRecords must forget the scuttled ship");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void spaceExitHeightOffsetOverridesShipTravelExitHeight(GameTestHelper test) {
        var level = test.getLevel();
        int maxY = me.moltea.unbound.mc.world.Levels.maxY(level);
        int original = io.github.finkkk.unboundtweaks.TweaksConfig.options().spaceExitHeightOffset();
        try {
            io.github.finkkk.unboundtweaks.TweaksConfig.setSpaceExitHeightOffset(96);
            test.assertTrue(me.moltea.unbound.space.ShipTravel.exitHeight(level) == maxY + 96,
                    "Default offset 96 must yield maxY + 96");

            io.github.finkkk.unboundtweaks.TweaksConfig.setSpaceExitHeightOffset(220);
            test.assertTrue(me.moltea.unbound.space.ShipTravel.exitHeight(level) == maxY + 220,
                    "Configured offset 220 must yield maxY + 220");
        } finally {
            io.github.finkkk.unboundtweaks.TweaksConfig.setSpaceExitHeightOffset(original);
        }
        test.succeed();
    }
}
