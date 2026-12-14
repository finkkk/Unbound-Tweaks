package io.github.finkkk.unboundtweaks.space;

import com.mojang.authlib.GameProfile;
import io.github.finkkk.unboundtweaks.TweaksConfig;
import io.github.finkkk.unboundtweaks.UnboundTweaks;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import me.moltea.unbound.space.SpaceMap;
import me.moltea.unbound.space.station.own.OwnStation;
import me.moltea.unbound.space.station.own.OwnStations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(UnboundTweaks.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ServerPerformanceGameTests {
    @GameTest(template = "empty")
    public static void emptySpaceChunkSurvivesFinalSave(GameTestHelper test) {
        var space = test.getLevel().getServer().getLevel(SpaceMap.SOLAR_SYSTEM);
        if (space == null) {
            test.succeed();
            return;
        }
        ChunkPos pos = new ChunkPos(1750, -1750);
        boolean forced = space.setChunkForced(pos.x, pos.z, true);
        test.runAfterDelay(10, () -> {
            try {
                var chunk = space.getChunk(pos.x, pos.z);
                var blocks = space.getChunkSource();
                BlockPos block = pos.getWorldPosition().atY(64);
                chunk.setBlockState(block, Blocks.STONE.defaultBlockState(), false);
                blocks.save(true);
                test.assertTrue(hasSavedStone(blocks.chunkMap.read(pos).join().orElseThrow()),
                        "The first save must contain the stone");

                chunk.setBlockState(block, Blocks.AIR.defaultBlockState(), false);
                NeoForge.EVENT_BUS.post(new ChunkEvent.Unload(chunk));
                test.assertTrue(SpaceChunkSaveFix.mustSave(space, pos), "Unload is posted before the final save");
                blocks.save(true);
                test.assertTrue(!hasSavedStone(blocks.chunkMap.read(pos).join().orElseThrow()),
                        "Saving the empty chunk must replace the old stone on disk");
            } finally {
                if (forced) {
                    space.setChunkForced(pos.x, pos.z, false);
                }
            }
            test.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void stationGuardKeepsDiagonalHalo(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var level = server.getLevel(SpaceMap.SOLAR_SYSTEM);
        if (level == null) {
            test.succeed();
            return;
        }
        var stations = OwnStations.of(server);
        var center = new Vec3(30000.5, 64, 30000.5);
        var station = new OwnStation("earth", 39, UUID.randomUUID(), "Owner", 0, Map.of(), Optional.empty(),
                center, true, List.of(), 1L, List.of(), List.of(), List.of(), "", 0);
        boolean original = TweaksConfig.options().stationBuildLimitEnabled();
        try {
            TweaksConfig.setStationBuildLimitEnabled(true);
            stations.put(station);
            int offset = TweaksConfig.options().stationBuildRadius() + (int) StationBuildGuard.GUARD_HALO - 2;
            var corner = BlockPos.containing(center.add(offset, 0, offset));
            var placement = StationBuildGuard.checkPlacement(level, corner);
            test.assertTrue(placement.blocked() && placement.nearbyStation() == station,
                    "A placement on the diagonal of the square halo must still identify its station");
            var nearCenter = new BlockPos((int) center.x, (int) center.y, (int) center.z);
            var overlapping = AABB.of(BoundingBox.fromCorners(nearCenter, nearCenter.offset(1, 1, 1)));
            var protectedBoxes = StationResidueCleaner.collectOtherStationBoxes(server, level, "earth_38", overlapping);
            test.assertTrue(StationResidueCleaner.isInsideAny(protectedBoxes, nearCenter),
                    "Both cleanup paths must protect the neighboring station's overlapping area");
        } finally {
            stations.remove(station.id());
            TweaksConfig.setStationBuildLimitEnabled(original);
        }
        test.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void stationGuardChecksBucketDestinationWithoutBlockingInteraction(GameTestHelper test) {
        var server = test.getLevel().getServer();
        var space = server.getLevel(SpaceMap.SOLAR_SYSTEM);
        if (space == null) {
            test.succeed();
            return;
        }
        var stations = OwnStations.of(server);
        var inside = new BlockPos(41000, 80, 41000);
        var outside = inside.offset(TweaksConfig.options().stationBuildRadius() + 4, 0, 0);
        var station = new OwnStation("earth", 40, UUID.randomUUID(), "Owner", 0, Map.of(), Optional.empty(),
                inside.getCenter(), true, List.of(), 1L, List.of(), List.of(), List.of(), "", 0);
        var player = new FakePlayer(space, new GameProfile(UUID.randomUUID(), "bucket-test"));
        // The solar system is ultra-warm, so water evaporates even when placement is allowed.
        var bucket = (BucketItem) Items.LAVA_BUCKET;
        var stack = new ItemStack(bucket);
        var hit = new BlockHitResult(outside.getCenter(), Direction.UP, outside, false);
        boolean enabled = TweaksConfig.options().stationBuildLimitEnabled();
        try {
            TweaksConfig.setStationBuildLimitEnabled(true);
            stations.put(station);
            space.setBlockAndUpdate(outside, Blocks.CHEST.defaultBlockState());
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STONE));
            var interaction = new PlayerInteractEvent.RightClickBlock(player, InteractionHand.MAIN_HAND, outside, hit);
            NeoForge.EVENT_BUS.post(interaction);
            test.assertTrue(!interaction.isCanceled(), "Holding a block should not prevent interacting with a chest");

            var above = outside.above();
            test.assertTrue(!bucket.emptyContents(player, space, outside, hit, stack)
                    && space.getFluidState(above).isEmpty(), "The bucket's adjacent fallback must respect the boundary");
            space.setBlockAndUpdate(inside, Blocks.AIR.defaultBlockState());
            test.assertTrue(bucket.emptyContents(player, space, inside, null, stack)
                    && !space.getFluidState(inside).isEmpty(), "A bucket can place lava inside a player's station");
        } finally {
            space.setBlockAndUpdate(inside, Blocks.AIR.defaultBlockState());
            space.setBlockAndUpdate(outside, Blocks.AIR.defaultBlockState());
            space.setBlockAndUpdate(outside.above(), Blocks.AIR.defaultBlockState());
            stations.remove(station.id());
            TweaksConfig.setStationBuildLimitEnabled(enabled);
        }
        test.succeed();
    }

    @GameTest(template = "empty")
    public static void sectionSweepResumesAtNextRow(GameTestHelper test) {
        var level = test.getLevel();
        var chunkPos = new ChunkPos(test.absolutePos(BlockPos.ZERO));
        var chunk = level.getChunk(chunkPos.x, chunkPos.z);
        BlockPos top = chunk.getPos().getWorldPosition().atY(72);
        BlockPos bottom = top.below();
        chunk.setBlockState(top, Blocks.STONE.defaultBlockState(), false);
        chunk.setBlockState(bottom, Blocks.STONE.defaultBlockState(), false);
        var box = BoundingBox.fromCorners(top, bottom);
        var sweep = new StationSectionSweep();
        var visited = new ArrayList<BlockPos>();
        try {
            long deadline = System.nanoTime() + 100_000_000L;
            boolean finished = sweep.advance(chunk, top.getY() >> 4, box, deadline, (pos, state) -> {
                visited.add(pos.immutable());
                while (!StationSectionSweep.expired(deadline)) {
                    LockSupport.parkNanos(deadline - System.nanoTime());
                }
            });
            test.assertTrue(!finished && visited.equals(List.of(top)), "The first pass should yield at the row boundary");
            finished = sweep.advance(chunk, top.getY() >> 4, box, System.nanoTime() + 1_000_000_000L,
                    (pos, state) -> visited.add(pos.immutable()));
            test.assertTrue(finished && visited.equals(List.of(top, bottom)), "Resuming should only visit the unfinished row");
        } finally {
            chunk.setBlockState(top, Blocks.AIR.defaultBlockState(), false);
            chunk.setBlockState(bottom, Blocks.AIR.defaultBlockState(), false);
        }
        test.succeed();
    }

    private static boolean hasSavedStone(CompoundTag chunk) {
        for (Tag value : chunk.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag section = (CompoundTag) value;
            for (Tag entry : section.getCompound("block_states").getList("palette", Tag.TAG_COMPOUND)) {
                if (((CompoundTag) entry).getString("Name").equals("minecraft:stone")) {
                    return true;
                }
            }
        }
        return false;
    }
}
