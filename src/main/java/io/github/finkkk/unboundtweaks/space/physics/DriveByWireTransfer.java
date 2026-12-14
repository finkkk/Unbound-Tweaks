package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/** Drive By Wire stores its graph in level saved data, outside the serialized Sable plots. */
record DriveByWireTransfer(List<Connection> connections, int plotYOffset) {
    private static final Logger LOGGER = LogUtils.getLogger();
    static final String HUB_KEY = "DriveByWireHub";
    private static final DriveByWireTransfer EMPTY = new DriveByWireTransfer(List.of(), 0);

    static DriveByWireTransfer capture(ServerLevel source, Set<ServerSubLevel> group, int plotYOffset) {
        if (!ModList.get().isLoaded("drivebywire") || ApiHolder.API == null) {
            return EMPTY;
        }
        try {
            var api = ApiHolder.API;
            Object manager = api.get().invoke(null, source);
            var data = (CompoundTag) api.save().invoke(manager, new CompoundTag());
            List<Connection> connections = new ArrayList<>();
            for (var entry : data.getList("Connections", Tag.TAG_COMPOUND)) {
                var tag = (CompoundTag) entry;
                var from = endpoint(source, group, BlockPos.of(tag.getLong("Source")));
                if (from == null) {
                    continue;
                }
                var to = endpoint(source, group, BlockPos.of(tag.getLong("Sink")));
                if (to != null) {
                    connections.add(new Connection(from, to, Direction.from3DDataValue(tag.getByte("Direction")), tag.getString("Channel")));
                }
            }
            return new DriveByWireTransfer(List.copyOf(connections), plotYOffset);
        } catch (ReflectiveOperationException exception) {
            throw new SableDimensionWarper.Rejected("engine", "Could not read Drive By Wire connections: " + exception);
        }
    }

    void install(ServerLevel target, ServerSubLevelContainer container) {
        if (connections.isEmpty()) {
            return;
        }
        for (var connection : connections) {
            connection.source().checkArrival(container);
            connection.sink().checkArrival(container);
        }
        var api = ApiHolder.API;
        try {
            for (var connection : connections) {
                var from = connection.source().pos().above(plotYOffset);
                var to = connection.sink().pos().above(plotYOffset);
                var side = connection.side();
                var channel = connection.channel();
                if ((boolean) api.hasConnection().invoke(null, target, from, to, side, channel)) {
                    continue;
                }
                Object result = api.createConnection().invoke(null, target, from, to, side, channel);
                if (!(boolean) api.isSuccess().invoke(result)) {
                    throw new IllegalStateException("Drive By Wire rejected " + from + " -> " + to + " (" + channel + "): " + result);
                }
            }
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Could not restore Drive By Wire connections", exception);
        }
    }

    void rebaseCarriedControllers(ServerLevel target, Collection<ServerPlayer> crew) {
        if (plotYOffset == 0 || connections.isEmpty()) {
            return;
        }
        Set<BlockPos> movedSources = new HashSet<>();
        for (var connection : connections) {
            movedSources.add(connection.source().pos());
        }
        for (var player : crew) {
            if (player.level() != target) {
                continue;
            }
            var inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                var item = inventory.getItem(slot);
                var existing = item.get(DataComponents.CUSTOM_DATA);
                if (existing != null) {
                    var data = existing.copyTag();
                    if (data.contains(HUB_KEY, Tag.TAG_LONG)) {
                        var hub = BlockPos.of(data.getLong(HUB_KEY));
                        if (movedSources.contains(hub)) {
                            rebaseHubTag(data, hub, plotYOffset);
                            item.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
                            inventory.setChanged();
                        }
                    }
                }
            }
        }
    }

    static void rebaseHubTag(CompoundTag tag, BlockPos hub, int plotYOffset) {
        long moved = hub.above(plotYOffset).asLong();
        tag.putLong(HUB_KEY, moved);
        if (tag.contains("Hub", Tag.TAG_LONG) && tag.getLong("Hub") == hub.asLong()) {
            tag.putLong("Hub", moved);
        }
    }

    private static Endpoint endpoint(ServerLevel level, Set<ServerSubLevel> group, BlockPos pos) {
        return Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel member && group.contains(member)
                ? new Endpoint(member.getUniqueId(), pos) : null;
    }

    private record Endpoint(UUID plot, BlockPos pos) {
        void checkArrival(ServerSubLevelContainer container) {
            if (!(container.getSubLevel(plot) instanceof ServerSubLevel member) || member.isRemoved()) {
                throw new IllegalStateException("Missing destination Drive By Wire plot " + plot);
            }
        }
    }

    private record Connection(Endpoint source, Endpoint sink, Direction side, String channel) {}

    private static final class ApiHolder {
        private static final Api API = resolve();

        private static Api resolve() {
            try {
                var manager = Class.forName("edn.stratodonut.drivebywire.wire.WireNetworkManager");
                var create = manager.getMethod("createConnection", Level.class, BlockPos.class, BlockPos.class, Direction.class, String.class);
                return new Api(manager.getMethod("get", Level.class), manager.getMethod("save", CompoundTag.class),
                        manager.getMethod("hasConnection", Level.class, BlockPos.class, BlockPos.class, Direction.class, String.class),
                        create, create.getReturnType().getMethod("isSuccess"));
            } catch (ReflectiveOperationException | LinkageError exception) {
                LOGGER.warn("This version of Drive By Wire does not expose the supported wire network methods", exception);
                return null;
            }
        }
    }

    private record Api(Method get, Method save, Method hasConnection, Method createConnection, Method isSuccess) {}
}
