package io.github.finkkk.unboundtweaks.space.physics;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

final class PhysicsArrivalPreload {
    static final int TIMEOUT_TICKS = 600;
    private static final int TICKET_RADIUS = 2;
    private static final TicketType<UUID> TICKET = TicketType.create("unboundtweaks:physics_spaceflight",
            Comparator.<UUID>naturalOrder(), TIMEOUT_TICKS + 20);

    private final ServerLevel target;
    private final UUID flightId;
    private final Set<ChunkPos> centers = new HashSet<>();
    private final Set<ChunkPos> terrain = new HashSet<>();

    PhysicsArrivalPreload(ServerLevel target, UUID flightId) {
        this.target = target;
        this.flightId = flightId;
    }

    void update(Set<ChunkPos> footprint) {
        if (centers.equals(footprint)) {
            return;
        }
        var chunks = target.getChunkSource();
        for (ChunkPos center : footprint) {
            if (centers.add(center)) {
                chunks.addRegionTicket(TICKET, center, TICKET_RADIUS, flightId);
            }
        }
        var iterator = centers.iterator();
        while (iterator.hasNext()) {
            ChunkPos center = iterator.next();
            if (!footprint.contains(center)) {
                chunks.removeRegionTicket(TICKET, center, TICKET_RADIUS, flightId);
                iterator.remove();
            }
        }
        terrain.clear();
        for (ChunkPos center : centers) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    terrain.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
        }
    }

    boolean ready() {
        var chunks = target.getChunkSource();
        return terrain.stream().allMatch(chunk -> chunks.getChunkNow(chunk.x, chunk.z) != null)
                && centers.stream().allMatch(chunk -> target.areEntitiesLoaded(chunk.toLong()));
    }

    String waitingSummary() {
        var chunks = target.getChunkSource();
        long missingTerrain = terrain.stream().filter(chunk -> chunks.getChunkNow(chunk.x, chunk.z) == null).count();
        long missingEntities = centers.stream().filter(chunk -> !target.areEntitiesLoaded(chunk.toLong())).count();
        return "terrain missing " + missingTerrain + "/" + terrain.size()
                + ", entities missing " + missingEntities + "/" + centers.size();
    }

    void release() {
        update(Set.of());
    }
}
