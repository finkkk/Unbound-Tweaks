package io.github.finkkk.unboundtweaks.space;

import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Resumes a top-down section sweep at the next row when the tick's work budget runs out. */
final class StationSectionSweep {
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private int nextRow;

    boolean advance(LevelChunk chunk, int sectionY, BoundingBox box, long deadline,
                    BiConsumer<BlockPos, BlockState> visit) {
        int index = chunk.getSectionIndexFromSectionY(sectionY);
        var sections = chunk.getSections();
        if (index < 0 || index >= sections.length) {
            reset();
            return true;
        }
        var section = sections[index];
        // Palette presence also catches stale section counts without rebuilding them on every visit.
        if (nextRow == 0 && section.hasOnlyAir() && !section.maybeHas(state -> !state.isAir())) {
            return true;
        }

        var chunkPos = chunk.getPos();
        int x0 = Math.max(box.minX(), chunkPos.getMinBlockX());
        int x1 = Math.min(box.maxX(), chunkPos.getMaxBlockX());
        int z0 = Math.max(box.minZ(), chunkPos.getMinBlockZ());
        int z1 = Math.min(box.maxZ(), chunkPos.getMaxBlockZ());
        int y0 = Math.max(box.minY(), sectionY << 4);
        int y1 = Math.min(box.maxY(), (sectionY << 4) + 15);
        if (x0 > x1 || z0 > z1 || y0 > y1) {
            reset();
            return true;
        }
        int depth = z1 - z0 + 1;
        int rows = (y1 - y0 + 1) * depth;
        while (nextRow < rows) {
            if (expired(deadline)) {
                return false;
            }
            int y = y1 - nextRow / depth;
            int z = z0 + nextRow % depth;
            for (int x = x0; x <= x1; x++) {
                pos.set(x, y, z);
                BlockState state = chunk.getBlockState(pos);
                if (!state.isAir()) {
                    visit.accept(pos, state);
                }
            }
            nextRow++;
        }
        reset();
        return true;
    }

    static boolean expired(long deadline) {
        return System.nanoTime() - deadline >= 0;
    }

    void reset() {
        nextRow = 0;
    }
}
