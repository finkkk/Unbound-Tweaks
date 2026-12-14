package io.github.finkkk.unboundtweaks.compat;

import me.moltea.unbound.space.SpaceMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

public final class SpaceCorpseCompat {
    private static final ResourceLocation CORPSE = ResourceLocation.fromNamespaceAndPath("corpse", "corpse");
    private static final String SPACE_GRAVITY_OVERRIDE = "unboundtweaks:space_corpse_gravity";

    private SpaceCorpseCompat() {}

    public static void register() {
        if (ModList.get().isLoaded(CORPSE.getNamespace())) {
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, SpaceCorpseCompat::onJoin);
        }
    }

    private static void onJoin(EntityJoinLevelEvent event) {
        var entity = event.getEntity();
        if (!(event.getLevel() instanceof ServerLevel level) || !CORPSE.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()))) {
            return;
        }
        var data = entity.getPersistentData();
        if (SpaceMap.isSpace(level)) {
            // Corpse skips its movement code when NoGravity is set, but still ticks its inventory and age normally.
            if (!entity.isNoGravity()) {
                entity.setNoGravity(true);
                data.putBoolean(SPACE_GRAVITY_OVERRIDE, true);
            }
            entity.setDeltaMovement(Vec3.ZERO);
        } else if (data.getBoolean(SPACE_GRAVITY_OVERRIDE)) {
            data.remove(SPACE_GRAVITY_OVERRIDE);
            entity.setNoGravity(false);
        }
    }
}
