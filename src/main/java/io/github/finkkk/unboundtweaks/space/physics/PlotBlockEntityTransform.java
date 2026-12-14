package io.github.finkkk.unboundtweaks.space.physics;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

record PlotBlockEntityTransform(ServerLevel source, ServerLevel target, Vector3dc oldAnchor,
                                Vector3dc newAnchor, Quaterniondc rotation, int plotYOffset,
                                Set<ServerSubLevel> group) {
    // Preserve absolute plot Y whenever it fits; otherwise move the entire group by the same
    // section-aligned amount. The matching adjustment to the pose pivot keeps world geometry fixed.
    void prepare(CompoundTag plot) {
        int offset = source.getMinSection() - target.getMinSection() + plotYOffset / 16;
        plot.remove("min_section_y");
        CompoundTag chunks = plot.getCompound("chunks");
        for (String key : chunks.getAllKeys()) {
            CompoundTag chunk = chunks.getCompound(key);
            CompoundTag original = chunk.getCompound("sections");
            CompoundTag sections = new CompoundTag();
            for (String section : original.getAllKeys()) {
                int index = Integer.parseInt(section) + offset;
                if (index < 0 || index >= target.getSectionsCount()) {
                    throw new IllegalArgumentException("Destination " + target.dimension().location()
                            + " cannot store plot section " + section + " at section index " + index);
                }
                sections.put(Integer.toString(index), original.get(section));
            }
            chunk.put("sections", sections);
            if (offset != 0 || source.getHeight() != target.getHeight()) {
                chunk.remove("heightmaps");
            }
            for (Tag blockEntity : chunk.getList("block_entities", Tag.TAG_COMPOUND)) {
                CompoundTag state = (CompoundTag) blockEntity;
                transformReferences(state, false);
                shiftStoredY(state);
            }
            for (String type : Set.of("block_ticks", "fluid_ticks")) {
                for (Tag tick : chunk.getList(type, Tag.TAG_COMPOUND)) {
                    shiftStoredY((CompoundTag) tick);
                }
            }
        }
    }

    private static final Set<String> POSITION_KEYS = Set.of("position", "pos", "worldpos", "worldposition",
            "anchor", "anchorpos", "anchorposition", "targetpos", "targetposition", "globalpos", "globalposition",
            "absolutepos", "absoluteposition", "worldanchor", "targetworldpos", "linkpos", "linkedpos",
            "source", "controller", "bearingpos", "attachpos", "attachmentpos", "connectedpos", "otherpos");

    private void shiftStoredY(CompoundTag tag) {
        if (plotYOffset != 0 && tag.contains("y", Tag.TAG_INT)) {
            tag.putInt("y", tag.getInt("y") + plotYOffset);
        }
    }

    private boolean belongsToMovingPlot(double x, double z) {
        return Sable.HELPER.getContaining(source, x, z) instanceof ServerSubLevel member && group.contains(member);
    }

    void transformReferences(CompoundTag compound, boolean position) {
        if (plotYOffset != 0 && compound.contains(DriveByWireTransfer.HUB_KEY, Tag.TAG_LONG)) {
            var hub = BlockPos.of(compound.getLong(DriveByWireTransfer.HUB_KEY));
            if (belongsToMovingPlot(hub.getX(), hub.getZ())) {
                DriveByWireTransfer.rebaseHubTag(compound, hub, plotYOffset);
            }
        }
        if (position && compound.contains("x", Tag.TAG_ANY_NUMERIC) && compound.contains("z", Tag.TAG_ANY_NUMERIC)
                && belongsToMovingPlot(compound.getDouble("x"), compound.getDouble("z"))) {
            shiftStoredY(compound);
        }
        for (String key : compound.getAllKeys()) {
            String normalized = key.replace("_", "").toLowerCase(java.util.Locale.ROOT);
            Tag value = compound.get(key);
            Tag moved = transformReference(value, POSITION_KEYS.contains(normalized));
            if (moved != value) {
                compound.put(key, moved);
            }
        }
    }

    private Tag transformReference(Tag tag, boolean position) {
        if (tag instanceof CompoundTag compound) {
            transformReferences(compound, position);
        } else if (position && plotYOffset != 0 && tag instanceof IntArrayTag array && array.size() == 3) {
            int[] xyz = array.getAsIntArray();
            if (belongsToMovingPlot(xyz[0], xyz[2])) {
                return new IntArrayTag(new int[]{xyz[0], xyz[1] + plotYOffset, xyz[2]});
            }
        } else if (position && plotYOffset != 0 && tag instanceof LongTag packed) {
            BlockPos point = BlockPos.of(packed.getAsLong());
            if (belongsToMovingPlot(point.getX(), point.getZ())) {
                return LongTag.valueOf(point.offset(0, plotYOffset, 0).asLong());
            }
        } else if (tag instanceof ListTag list) {
            if (position && list.size() == 3 && list.getElementType() == Tag.TAG_DOUBLE) {
                Vector3d vector = new Vector3d(list.getDouble(0), list.getDouble(1), list.getDouble(2));
                if (belongsToMovingPlot(vector.x, vector.z)) {
                    vector.y += plotYOffset;
                    list.set(1, DoubleTag.valueOf(vector.y));
                } else if (vector.isFinite() && !Sable.HELPER.isInPlotGrid(source, vector)) {
                    rotation.transform(vector.sub(oldAnchor)).add(newAnchor);
                    list.set(0, DoubleTag.valueOf(vector.x));
                    list.set(1, DoubleTag.valueOf(vector.y));
                    list.set(2, DoubleTag.valueOf(vector.z));
                }
            } else if (list.getElementType() == Tag.TAG_COMPOUND || list.getElementType() == Tag.TAG_LIST) {
                for (int i = 0; i < list.size(); i++) {
                    list.set(i, transformReference(list.get(i), position));
                }
            }
        }
        return tag;
    }
}
