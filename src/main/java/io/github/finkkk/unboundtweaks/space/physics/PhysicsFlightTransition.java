package io.github.finkkk.unboundtweaks.space.physics;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import me.moltea.unbound.space.SpaceMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

final class PhysicsFlightTransition {
    // The stock shutter closes in 350 ms. Give it eight ticks before sending the dimension change.
    private static final int CLOSE_TICKS = 8;

    private final PhysicsFlightPayloads.Begin begin;
    private final PhysicsFlightPayloads.Cancel cancel;
    private final Set<ServerPlayer> closing = new HashSet<>();
    private int lastStartTick;

    PhysicsFlightTransition(ServerLevel source, UnboundPhysicsRoutes.Route route) {
        UUID id = UUID.randomUUID();
        var body = route.body();
        var space = route.reentry() ? source.dimension() : route.target().dimension();
        begin = new PhysicsFlightPayloads.Begin(id, body.id(), SpaceMap.name(body), space.location(), route.reentry());
        cancel = new PhysicsFlightPayloads.Cancel(id);
    }

    boolean ready(List<ServerPlayer> crew, int tick) {
        closing.removeIf(player -> {
            if (crew.contains(player)) {
                return false;
            }
            cancel(player);
            return true;
        });
        for (ServerPlayer player : crew) {
            if (!player.hasDisconnected() && player.connection.hasChannel(PhysicsFlightPayloads.Begin.TYPE)
                    && player.connection.hasChannel(PhysicsFlightPayloads.Cancel.TYPE)
                    && closing.add(player)) {
                PacketDistributor.sendToPlayer(player, begin);
                // A rider who boards during the transition still gets the full closing animation.
                lastStartTick = tick;
            }
        }
        return closing.isEmpty() || tick - lastStartTick >= CLOSE_TICKS;
    }

    void cancel() {
        closing.forEach(this::cancel);
        closing.clear();
    }

    void finish(ServerLevel destination) {
        // Arriving riders reopen via the stock shutter once the destination has drawn.
        closing.stream().filter(player -> player.serverLevel() != destination).forEach(this::cancel);
        closing.clear();
    }

    private void cancel(ServerPlayer player) {
        if (!player.hasDisconnected() && player.connection.hasChannel(PhysicsFlightPayloads.Cancel.TYPE)) {
            PacketDistributor.sendToPlayer(player, cancel);
        }
    }
}
