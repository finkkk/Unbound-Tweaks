package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.github.finkkk.unboundtweaks.item.TweaksItems;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipRow;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.ShipStatus;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Snapshot;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import me.moltea.unbound.registry.ModEntities;
import me.moltea.unbound.space.ShipCatalog;
import me.moltea.unbound.space.ShipEntity;
import me.moltea.unbound.space.ship.ShipRecords;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class ShipFleetGameTests {
    @GameTest(template = "empty")
    public static void shipTerminalItemAndRecipeAreRegistered(GameTestHelper test) {
        var item = BuiltInRegistries.ITEM.get(UnboundTweaks.id("ship_terminal"));
        test.assertTrue(item == TweaksItems.SHIP_TERMINAL.get(),
                "Ship Terminal item must be registered under unboundtweaks:ship_terminal");
        test.assertTrue(item.getDefaultMaxStackSize() == 1,
                "Ship Terminal must stack to 1");

        var recipe = test.getLevel().getServer().getRecipeManager().byKey(UnboundTweaks.id("ship_terminal"));
        test.assertTrue(recipe.isPresent(),
                "Ship Terminal crafting recipe must be loaded by RecipeManager");

        var permit = BuiltInRegistries.ITEM.get(UnboundTweaks.id("ship_slot_permit"));
        test.assertTrue(permit == TweaksItems.SHIP_SLOT_PERMIT.get(),
                "Ship Slot Permit item must be registered under unboundtweaks:ship_slot_permit");
        test.assertTrue(permit.getDefaultMaxStackSize() == 16,
                "Ship Slot Permit must stack to 16");
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void shipLimitCommandUpdatesAndRejectsUnauthorizedSources(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var console = server.createCommandSourceStack().withSuppressedOutput();
        var commands = server.getCommands();
        int originalDefault = TweaksConfig.options().shipLimits().base();
        int originalLimit = TweaksConfig.options().shipLimits().max();
        boolean originalExempt = TweaksConfig.options().shipLimits().exemptOps();
        boolean originalEnabled = TweaksConfig.options().shipLimits().enabled();
        UUID testPlayer = UUID.randomUUID();
        try {
            TweaksConfig.setShipLimitEnabled(true);
            commands.performPrefixedCommand(console, "unboundtweaks ships default 3");
            test.assertTrue(TweaksConfig.options().shipLimits().base() == 3,
                    "OP command must update defaultShipsPerPlayer to 3");

            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks ships default 1");
            test.assertTrue(TweaksConfig.options().shipLimits().base() == 3,
                    "Unauthorized source must not change defaultShipsPerPlayer");

            commands.performPrefixedCommand(console, "unboundtweaks ships limit 6");
            test.assertTrue(TweaksConfig.options().shipLimits().max() == 6,
                    "OP command must update maxShipsPerPlayer to 6");

            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks ships limit 1");
            test.assertTrue(TweaksConfig.options().shipLimits().max() == 6,
                    "Unauthorized source must not change maxShipsPerPlayer");

            var baseStatus = ShipFleetManager.quotaStatus(server, testPlayer);
            test.assertTrue(baseStatus.effectiveLimit() == 3 && baseStatus.remainingExpandable() == 3,
                    "Fresh player quota must equal default (3) with 3 expansions remaining up to 6");

            ShipQuotaData.of(server).addBonusSlots(testPlayer, 2);
            var expandedStatus = ShipFleetManager.quotaStatus(server, testPlayer);
            test.assertTrue(expandedStatus.effectiveLimit() == 5 && expandedStatus.remainingExpandable() == 1,
                    "Adding 2 bonus slots must raise effective limit to 5 with 1 expansion remaining");

            ShipQuotaData.of(server).addBonusSlots(testPlayer, 5);
            var cappedStatus = ShipFleetManager.quotaStatus(server, testPlayer);
            test.assertTrue(cappedStatus.effectiveLimit() == 6 && cappedStatus.remainingExpandable() == 0,
                    "Effective limit must be capped at server maxShipsPerPlayer (6)");

            Snapshot playerSnap = ShipFleetManager.buildSnapshot(server, testPlayer, false, false);
            test.assertTrue(playerSnap.limit() == 6,
                    "Terminal snapshot must reflect player's expanded effective quota");

            commands.performPrefixedCommand(console, "unboundtweaks ships exemptOp true");
            test.assertTrue(TweaksConfig.options().shipLimits().exemptOps(),
                    "OP command must enable shipLimitExemptOps");

            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks ships exemptOp false");
            test.assertTrue(TweaksConfig.options().shipLimits().exemptOps(),
                    "Unauthorized source must not change shipLimitExemptOps");

            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks ships enabled false");
            test.assertTrue(TweaksConfig.options().shipLimits().enabled(), "Only operators may disable ship limits");
            commands.performPrefixedCommand(console, "unboundtweaks ships enabled false");
            test.assertTrue(TweaksConfig.options().shipLimits().max() == 6, "Disabling limits preserves the configured maximum");
            var disabled = ShipFleetManager.buildSnapshot(server, testPlayer, false, false);
            test.assertTrue(disabled.unlimited() && disabled.remaining() == -1, "Disabling limits reports unlimited");
            test.assertTrue(ShipQuotaData.of(server).bonusSlots(testPlayer) == 7, "Bonus slots survive while limits are disabled");
            commands.performPrefixedCommand(console, "unboundtweaks ships enabled true");
            test.assertTrue(ShipFleetManager.buildSnapshot(server, testPlayer, false, false).allowed() == 6,
                    "Re-enabling restores the configured maximum and earned bonus");

            TweaksConfig.setDefaultShipsPerPlayer(0);
            ShipQuotaData.of(server).setBonusSlots(testPlayer, 0);
            var zeroQuota = ShipFleetManager.buildSnapshot(server, testPlayer, false, false);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                Snapshot.STREAM_CODEC.encode(buffer, zeroQuota);
                var decoded = Snapshot.STREAM_CODEC.decode(buffer);
                test.assertTrue(!decoded.unlimited() && decoded.allowed() == 0 && decoded.remaining() == 0,
                        "A zero allowance remains bounded after encoding");
            } finally {
                buffer.release();
            }

            commands.performPrefixedCommand(console, "unboundtweaks ships limit 0");
            test.assertTrue(TweaksConfig.options().shipLimits().max() == 0,
                    "OP command must allow resetting maxShipsPerPlayer to 0 (unlimited)");
            var unlimitedStatus = ShipFleetManager.quotaStatus(server, testPlayer);
            test.assertTrue(unlimitedStatus.maxLimit() == 0 && unlimitedStatus.effectiveLimit() == 0,
                    "When maxShipsPerPlayer is 0, effective limit must report unlimited (0)");
        } finally {
            ShipQuotaData.of(server).setBonusSlots(testPlayer, 0);
            TweaksConfig.setDefaultShipsPerPlayer(originalDefault);
            TweaksConfig.setMaxShipsPerPlayer(originalLimit);
            TweaksConfig.setShipLimitExemptOps(originalExempt);
            TweaksConfig.setShipLimitEnabled(originalEnabled);
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void ownedShipCountAndTerminalPacketRoundTripWork(GameTestHelper test) {
        var level = test.getLevel();
        var server = level.getServer();
        UUID ownerA = UUID.randomUUID();
        UUID ownerB = UUID.randomUUID();
        ShipEntity shipA = ModEntities.SHIP.get().create(level);
        ShipEntity shipB = ModEntities.SHIP.get().create(level);
        test.assertTrue(shipA != null && shipB != null, "ShipEntity instances must be creatable");
        try {
            var form = ShipCatalog.FORMS.getFirst();
            shipA.setForm(form);
            shipA.kit().setOwner(ownerA, "Alice");
            shipA.moveTo(100.5, 80.0, -45.2, 0.0f, 0.0f);
            level.addFreshEntity(shipA);
            ShipRecords.update(shipA, true);

            shipB.setForm(form);
            shipB.kit().setOwner(ownerB, "Bob");
            shipB.moveTo(-250.0, 92.0, 310.0, 0.0f, 0.0f);
            level.addFreshEntity(shipB);
            ShipRecords.update(shipB, true);

            test.assertTrue(ShipFleetManager.countOwnedShips(server, ownerA) == 1,
                    "Owner A must have exactly 1 registered ship");
            test.assertTrue(ShipFleetManager.countOwnedShips(server, ownerB) == 1,
                    "Owner B must have exactly 1 registered ship");
            test.assertTrue(ShipFleetManager.countInstalledModules(shipA.kit().moduleIds()) == 0,
                    "Fresh ship with 9 empty padded slots must report 0 installed modules");
            test.assertTrue(ShipFleetManager.countInstalledModules(List.of("", "drive", "", "shield", "")) == 2,
                    "countInstalledModules must count only non-blank module IDs");

            ShipRow row = new ShipRow(
                    shipA.getUUID(),
                    form.id(),
                    "Pioneer",
                    "Alice",
                    true,
                    "S",
                    Level.OVERWORLD.location(),
                    100, 80, -46,
                    ShipStatus.PARKED,
                    2,
                    5
            );
            Snapshot original = new Snapshot(true, true, 3, false, 1, 2, false, List.of(row));
            test.assertTrue(original.remaining() == 2, "Remaining quota must equal limit - totalOwned");

            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            Snapshot.STREAM_CODEC.encode(buf, original);
            Snapshot decoded = Snapshot.STREAM_CODEC.decode(buf);
            test.assertTrue(decoded.equals(original), "Snapshot StreamCodec must round-trip losslessly");
            test.assertTrue(decoded.remaining() == 2, "Decoded snapshot remaining quota must match");

            Snapshot aliceNormal = ShipFleetManager.buildSnapshot(server, ownerA, false, true);
            test.assertTrue(!aliceNormal.viewerIsOp(), "Normal viewer snapshot must mark viewerIsOp=false");
            test.assertTrue(aliceNormal.totalOwned() == 1 && aliceNormal.totalVisible() == 1,
                    "Normal viewer must see only their own 1 ship");
            test.assertTrue(aliceNormal.ships().size() == 1
                            && aliceNormal.ships().getFirst().shipId().equals(shipA.getUUID())
                            && aliceNormal.ships().getFirst().isMine()
                            && "Alice".equals(aliceNormal.ships().getFirst().ownerName()),
                    "Normal viewer must receive only Alice's ship and never Bob's");

            Snapshot aliceOp = ShipFleetManager.buildSnapshot(server, ownerA, true, true);
            test.assertTrue(aliceOp.viewerIsOp(), "OP viewer snapshot must mark viewerIsOp=true");
            test.assertTrue(aliceOp.totalOwned() == 1 && aliceOp.totalVisible() >= 2,
                    "OP viewer must report own count=1 and server-wide visible count>=2");
            ShipRow opRowA = aliceOp.ships().stream()
                    .filter(r -> r.shipId().equals(shipA.getUUID()))
                    .findFirst().orElse(null);
            ShipRow opRowB = aliceOp.ships().stream()
                    .filter(r -> r.shipId().equals(shipB.getUUID()))
                    .findFirst().orElse(null);
            test.assertTrue(opRowA != null && opRowA.isMine() && "Alice".equals(opRowA.ownerName()),
                    "OP snapshot must include Alice's own ship with isMine=true");
            test.assertTrue(opRowB != null && !opRowB.isMine() && "Bob".equals(opRowB.ownerName()),
                    "OP snapshot must include Bob's ship with isMine=false and ownerName=Bob");
        } finally {
            UUID idA = shipA.getUUID();
            UUID idB = shipB.getUUID();
            shipA.discard();
            shipB.discard();
            ShipRecords.forget(server, idA);
            ShipRecords.forget(server, idB);
        }
        test.succeed();
    }
}
