package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.space.physics.PhysicsFlightPayloads;
import java.util.UUID;
import me.moltea.unbound.client.space.ShipShutter;
import me.moltea.unbound.client.space.andromeda.PlanetLook;
import me.moltea.unbound.space.SpaceMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

public final class ClientPhysicsFlight {
    private static final String SHUTTER_TEXT = "ship.unbound.shutter.";
    private static final int DEFAULT_ACCENT = 0xff5ce8f0;
    private static UUID active;
    private static Presentation starting;

    private ClientPhysicsFlight() {}

    static void install() {
        PhysicsFlightPayloads.setClientHandlers(ClientPhysicsFlight::begin, ClientPhysicsFlight::cancel);
        NeoForge.EVENT_BUS.addListener(ClientPhysicsFlight::onTick);
        NeoForge.EVENT_BUS.addListener(ClientPhysicsFlight::onLogout);
    }

    private static void begin(PhysicsFlightPayloads.Begin packet) {
        if (Minecraft.getInstance().level == null) {
            return;
        }
        Component space = SpaceMap.spaceName(ResourceKey.create(Registries.DIMENSION, packet.space()));
        Component from = packet.reentry() ? space : packet.bodyName();
        Component to = packet.reentry() ? packet.bodyName() : space;
        Component caption = packet.reentry() ? Component.translatable(SHUTTER_TEXT + "in", packet.bodyName())
                : Component.translatable(SHUTTER_TEXT + "out");
        starting = new Presentation(from, to, PlanetLook.accent(packet.bodyId(), DEFAULT_ACCENT));
        try {
            ShipShutter.begin(caption, Component.translatable(SHUTTER_TEXT + "route", from, to));
        } finally {
            starting = null;
        }
        active = packet.id();
    }

    public static Presentation starting() {
        return starting;
    }

    public static boolean receivingTerrain() {
        return active != null && Minecraft.getInstance().screen instanceof ReceivingLevelScreen;
    }

    private static void cancel(PhysicsFlightPayloads.Cancel packet) {
        if (packet.id().equals(active)) {
            ShipShutter.release();
            active = null;
        }
    }

    private static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        if (active != null) {
            ShipShutter.release();
            active = null;
        }
    }

    private static void onTick(ClientTickEvent.Post event) {
        if (active != null && !ShipShutter.active()) {
            active = null;
        }
    }

    public record Presentation(Component from, Component to, int accent) {}
}
