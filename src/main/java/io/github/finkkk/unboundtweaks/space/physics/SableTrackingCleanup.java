package io.github.finkkk.unboundtweaks.space.physics;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

final class SableTrackingCleanup {
    private SableTrackingCleanup() {}

    static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            var from = player.serverLevel().getServer().getLevel(event.getFrom());
            if (from == null) {
                return;
            }
            var previous = SubLevelContainer.getContainer(from);
            if (previous != null) {
                for (var plot : previous.getAllSubLevels()) {
                    if (plot instanceof ServerSubLevel member) {
                        member.getTrackingPlayers().remove(player.getUUID());
                    }
                }
            }
        }
    }
}
