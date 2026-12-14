package io.github.finkkk.unboundtweaks.space.physics;

import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

/** A snapshot of loaded actor connections for one level. Connections can be reported by either endpoint. */
final class SableConnectionGraph {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<Class<?>> UNASKABLE_ACTORS = new HashSet<>();
    private final Map<ServerSubLevel, Set<ServerSubLevel>> links = new LinkedHashMap<>();

    SableConnectionGraph(ServerLevel level) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) {
            return;
        }
        for (SubLevel candidate : container.getAllSubLevels()) {
            if (!(candidate instanceof ServerSubLevel member) || member.isRemoved()) {
                continue;
            }
            for (var actor : member.getPlot().getBlockEntityActors()) {
                if (UNASKABLE_ACTORS.contains(actor.getClass())) {
                    continue;
                }
                try {
                    Iterable<SubLevel> dependencies = actor.sable$getConnectionDependencies();
                    if (dependencies == null) {
                        continue;
                    }
                    for (SubLevel dependency : dependencies) {
                        if (dependency instanceof ServerSubLevel peer && peer.getLevel() == level && !peer.isRemoved()) {
                            links.computeIfAbsent(member, key -> new LinkedHashSet<>()).add(peer);
                            links.computeIfAbsent(peer, key -> new LinkedHashSet<>()).add(member);
                        }
                    }
                } catch (LinkageError | RuntimeException exception) {
                    UNASKABLE_ACTORS.add(actor.getClass());
                    LOGGER.warn("Skipping Sable connection queries for {}", actor.getClass().getName(), exception);
                }
            }
        }
    }

    Set<ServerSubLevel> group(ServerSubLevel root) {
        Set<ServerSubLevel> group = new LinkedHashSet<>();
        var queue = new ArrayDeque<ServerSubLevel>();
        group.add(root);
        queue.add(root);
        while (!queue.isEmpty()) {
            for (ServerSubLevel neighbor : links.getOrDefault(queue.removeFirst(), Set.of())) {
                if (group.add(neighbor)) {
                    queue.addLast(neighbor);
                }
            }
        }
        return group;
    }
}
