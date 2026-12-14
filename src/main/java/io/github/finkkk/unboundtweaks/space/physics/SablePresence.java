package io.github.finkkk.unboundtweaks.space.physics;

import net.minecraft.server.MinecraftServer;
import net.neoforged.fml.ModList;

public final class SablePresence {
    private SablePresence() {}

    public static boolean isSableLoaded() {
        return ModList.get().isLoaded("sable");
    }

    public static boolean isDimensionalSableLoaded() {
        return ModList.get().isLoaded("dimensional_sable");
    }

    public static void register() {
        if (isSableLoaded()) {
            PhysicsSpaceflightManager.register();
        }
    }

    static void cancelPending(MinecraftServer server) {
        if (isSableLoaded()) {
            PhysicsSpaceflightManager.cancelPending(server);
        }
    }
}
