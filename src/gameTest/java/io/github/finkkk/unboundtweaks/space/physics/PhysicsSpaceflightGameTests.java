package io.github.finkkk.unboundtweaks.space.physics;

import io.github.finkkk.unboundtweaks.TweaksConfig;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import me.moltea.unbound.space.SpaceMap;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("unboundtweaks")
@PrefixGameTestTemplate(false)
public final class PhysicsSpaceflightGameTests {
    @GameTest(template = "empty")
    public static void liveSwitchBlocksBothDirections(GameTestHelper test) {
        var world = test.getLevel();
        var server = world.getServer();
        var console = server.createCommandSourceStack().withSuppressedOutput();
        var commands = server.getCommands();
        var earth = SpaceMap.EARTH;
        Vec3 from = earth.center().add(earth.entry() + 5, 0, 0);
        Vec3 to = earth.center().add(-earth.entry() - 5, 0, 0);
        double fraction = UnboundPhysicsRoutes.entryFraction(from, to, earth.center(), earth.entry());
        test.assertTrue(fraction > 0 && fraction < 1, "Swept path should find Earth even when both endpoints are outside");
        // The default GameTest flat world loads only the three vanilla dimensions.
        var departure = new UnboundPhysicsRoutes.Route(server.getLevel(Level.NETHER), from, earth, false);
        var reentry = new UnboundPhysicsRoutes.Route(world, to, earth, true);

        boolean original = TweaksConfig.physicsSpaceflight().enabled();
        try {
            commands.performPrefixedCommand(console, "unboundtweaks physics enabled false");
            test.assertTrue(!TweaksConfig.physicsSpaceflight().enabled(), "The command should take effect immediately");
            for (var route : List.of(departure, reentry)) {
                var denial = route.denial(List.of(), TweaksConfig.physicsSpaceflight());
                test.assertTrue(denial != null && denial.getContents() instanceof TranslatableContents contents
                                && contents.getKey().equals(UnboundPhysicsRoutes.MESSAGE + "disabled"),
                        "Both directions should produce the disabled message");
            }
            commands.performPrefixedCommand(console.withPermission(0), "unboundtweaks physics enabled true");
            test.assertTrue(!TweaksConfig.physicsSpaceflight().enabled(), "Unauthorized sources cannot change the switch");
            commands.performPrefixedCommand(console, "unboundtweaks physics enabled true");
            test.assertTrue(TweaksConfig.physicsSpaceflight().enabled(), "The command should resume flight immediately");
            test.assertTrue(departure.denial(List.of(), new TweaksConfig.PhysicsSpaceflightOptions(true, true, 1, 100)) != null,
                    "Departure requires sufficient exploration when configured");
            test.assertTrue(reentry.denial(List.of(), new TweaksConfig.PhysicsSpaceflightOptions(true, true, 0, 100)) != null,
                    "Reentry requires an unlocked crew member when configured");
            var unrestricted = new TweaksConfig.PhysicsSpaceflightOptions(true, false, 0, 100);
            test.assertTrue(departure.denial(List.of(), unrestricted) == null && reentry.denial(List.of(), unrestricted) == null,
                    "Enabled routes with no progress restrictions should pass the policy gate");
            test.succeed();
        } finally {
            TweaksConfig.setPhysicsSpaceflightEnabled(original);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 650)
    public static void reentryPreloadFollowsChangingFootprint(GameTestHelper test) {
        var target = test.getLevel().getServer().overworld();
        var chunks = target.getChunkSource();
        var initial = new ChunkPos(501, -500);
        var added = new ChunkPos(initial.x + 4, initial.z);
        test.assertTrue(chunks.getChunkNow(initial.x, initial.z) == null
                        && chunks.getChunkNow(added.x, added.z) == null,
                "Both Overworld chunks must start unloaded");

        var preload = new PhysicsArrivalPreload(target, UUID.randomUUID());
        test.runAfterDelay(PhysicsArrivalPreload.TIMEOUT_TICKS, () -> {
            String summary = preload.waitingSummary();
            preload.release();
            test.fail("Reentry tickets did not prepare the landing area: " + summary);
        });
        preload.update(Set.of(initial));
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(preload.ready(), "Waiting for the initial return footprint"))
                .thenExecute(() -> {
                    test.assertTrue(chunks.getChunkNow(added.x, added.z) == null,
                            "The new footprint must extend beyond the original ticket");
                    preload.update(Set.of(initial, added));
                    test.assertTrue(!preload.ready(), "Do not enter before the new footprint loads");
                })
                .thenWaitUntil(() -> test.assertTrue(preload.ready(), "Waiting for the expanded return footprint"))
                .thenExecute(() -> {
                    test.assertTrue(target.areEntitiesLoaded(added.toLong()), "Load entities in the new ship footprint");
                    test.assertTrue(chunks.getChunkNow(added.x + 1, added.z + 1) != null,
                            "Also load terrain around the new footprint");
                    preload.release();
                })
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 250)
    public static void sablePlotRoundTrip(GameTestHelper test) {
        if (!SablePresence.isSableLoaded()) {
            test.succeed();
            return;
        }
        SableFlightTestScenario.roundTrip(test);
    }

    @GameTest(template = "empty", timeoutTicks = 250)
    public static void highAltitudeSablePlotRebases(GameTestHelper test) {
        if (!SablePresence.isSableLoaded()) {
            test.succeed();
            return;
        }
        SableFlightTestScenario.roundTripAboveTargetCeiling(test);
    }
}
