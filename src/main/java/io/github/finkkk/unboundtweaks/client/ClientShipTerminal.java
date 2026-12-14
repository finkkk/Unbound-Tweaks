package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.space.ShipFleetManager;
import io.github.finkkk.unboundtweaks.space.ShipTerminalPackets.Snapshot;
import net.minecraft.client.Minecraft;

/**
 * 星舰管理终端客户端网络消息分发器。
 */
final class ClientShipTerminal {
    private ClientShipTerminal() {}

    static void install() {
        ShipFleetManager.installClientHandler(ClientShipTerminal::onSnapshot);
    }

    private static void onSnapshot(Snapshot snapshot) {
        Minecraft client = Minecraft.getInstance();
        if (snapshot.openScreen()) {
            client.setScreen(new ShipTerminalScreen(snapshot));
            return;
        }
        if (client.screen instanceof ShipTerminalScreen screen) {
            screen.acceptRefresh(snapshot);
        }
    }
}
