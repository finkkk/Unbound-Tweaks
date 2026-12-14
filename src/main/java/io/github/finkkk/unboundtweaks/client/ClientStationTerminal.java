package io.github.finkkk.unboundtweaks.client;

import io.github.finkkk.unboundtweaks.space.StationManager;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeleteFeedback;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.DeletePhase;
import io.github.finkkk.unboundtweaks.space.StationTerminalPackets.Snapshot;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * 太空站管理终端客户端网络消息分发器。
 */
final class ClientStationTerminal {
    private ClientStationTerminal() {}

    static void install() {
        StationManager.installClientHandlers(
                ClientStationTerminal::onSnapshot,
                ClientStationTerminal::onDeleteFeedback
        );
    }

    private static void onSnapshot(Snapshot snapshot) {
        Minecraft client = Minecraft.getInstance();
        if (snapshot.openScreen()) {
            client.setScreen(new StationTerminalScreen(snapshot));
            return;
        }
        if (client.screen instanceof StationTerminalScreen screen) {
            screen.acceptRefresh(snapshot);
        }
    }

    private static void onDeleteFeedback(DeleteFeedback feedback) {
        Minecraft client = Minecraft.getInstance();
        if (client.screen instanceof StationTerminalScreen screen) {
            screen.acceptDeleteFeedback(feedback);
            return;
        }
        // 若管理员在等待异步校验期间关闭了终端界面，STARTED / WARNINGS 阶段由客户端补发到聊天栏（终态结果已由服务端同步至聊天栏）。
        if (client.player == null) {
            return;
        }
        if (feedback.phase() != DeletePhase.STARTED && feedback.phase() != DeletePhase.WARNINGS) {
            return;
        }
        ChatFormatting color = switch (feedback.phase()) {
            case STARTED, WARNINGS -> ChatFormatting.YELLOW;
            case SUCCEEDED -> ChatFormatting.GREEN;
            case BLOCKED, FAILED -> ChatFormatting.RED;
        };
        client.player.displayClientMessage(feedback.summary().copy().withStyle(color), false);
        for (Component reason : feedback.reasons()) {
            client.player.displayClientMessage(
                    Component.translatable("unboundtweaks.station_delete.reason_line", reason)
                            .withStyle(ChatFormatting.YELLOW),
                    false
            );
        }
        if (feedback.phase() == DeletePhase.WARNINGS && !feedback.stationId().isBlank()) {
            client.player.displayClientMessage(
                    Component.translatable("unboundtweaks.station_delete.command.force_hint", feedback.stationId())
                            .withStyle(ChatFormatting.AQUA),
                    false
            );
        }
    }
}
