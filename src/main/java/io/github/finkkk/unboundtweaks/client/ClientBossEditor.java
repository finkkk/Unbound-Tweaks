package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.boss.BossEditor;
import io.github.finkkk.unboundtweaks.boss.BossEditorPackets;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.client.Minecraft;

/**
 * Boss 编辑器客户端网络消息分发器。
 * <p>
 * 额外持有活动编辑器的弱引用，保证玩家正在查看“是否放弃修改”确认弹窗期间到达的服务端状态（如过期或撤权）
 * 仍能同步回原编辑界面，而不会被静默丢弃。
 */
final class ClientBossEditor {
    private static WeakReference<BossEditorScreen> activeEditor = new WeakReference<>(null);

    private ClientBossEditor() {}

    static void install() {
        BossEditor.installClientHandlers(ClientBossEditor::snapshot, ClientBossEditor::reply);
    }

    private static void snapshot(BossEditorPackets.Snapshot packet) {
        Minecraft client = Minecraft.getInstance();
        if (packet.status() == BossEditorPackets.Status.OPEN) {
            BossEditorScreen screen = new BossEditorScreen(packet);
            activeEditor = new WeakReference<>(screen);
            client.setScreen(screen);
            return;
        }
        BossEditorScreen screen = findMatchingScreen(client, packet.token());
        if (screen != null) {
            screen.accept(packet);
        }
    }

    private static void reply(BossEditorPackets.Reply packet) {
        BossEditorScreen screen = findMatchingScreen(Minecraft.getInstance(), packet.token());
        if (screen != null) {
            screen.accept(packet.status());
        }
    }

    private static BossEditorScreen findMatchingScreen(Minecraft client, UUID token) {
        if (client.screen instanceof BossEditorScreen screen && screen.matches(token)) {
            return screen;
        }
        BossEditorScreen tracked = activeEditor.get();
        if (tracked != null && tracked.matches(token) && tracked.isShowingConfirmation(client.screen)) {
            return tracked;
        }
        return null;
    }
}
