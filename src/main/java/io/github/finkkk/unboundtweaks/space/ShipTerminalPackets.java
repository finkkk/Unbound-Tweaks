package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 星舰管理终端在服务端与客户端之间的自定义网络负载定义。
 * <p>
 * 编解码阶段限制列表长度与字符串长度，防止异常或恶意数据包造成内存放大。
 */
public final class ShipTerminalPackets {
    static final int MAX_SHIPS = 512;
    static final int MAX_TEXT_LENGTH = 128;
    /** Unbound 0.18.0 船舶工坊拼装舰（ShipDesigns）的组合型 formId 可能包含多部件编码，单独放宽上限。 */
    static final int MAX_FORM_ID_LENGTH = 256;

    private ShipTerminalPackets() {}

    /**
     * 星舰实时/持久化运行状态（不展示未持久化的血量与燃料）。
     */
    public enum ShipStatus {
        WRECKED(0, "wrecked", 0xffff8d85),
        PILOTED(1, "piloted", 0xff7bf0c8),
        AUTOPILOT(2, "autopilot", 0xff79d8ff),
        PARKED(3, "parked", 0xff9ae69a),
        ADRIFT(4, "adrift", 0xff82d8e6),
        LOADED(5, "loaded", 0xffb8e0a8),
        UNLOADED(6, "unloaded", 0xff9fb0c4);

        private final int sortPriority;
        private final String translationSuffix;
        private final int color;

        ShipStatus(int sortPriority, String translationSuffix, int color) {
            this.sortPriority = sortPriority;
            this.translationSuffix = translationSuffix;
            this.color = color;
        }

        public int sortPriority() {
            return sortPriority;
        }

        public String translationKey() {
            return "unboundtweaks.ship_terminal.status." + translationSuffix;
        }

        public int color() {
            return color;
        }

        public boolean isLoaded() {
            return this != UNLOADED;
        }

        private static ShipStatus read(FriendlyByteBuf buf) {
            int ordinal = buf.readVarInt();
            ShipStatus[] values = values();
            if (ordinal < 0 || ordinal >= values.length) {
                throw new DecoderException("Invalid ShipStatus ordinal: " + ordinal);
            }
            return values[ordinal];
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(ordinal());
        }
    }

    /**
     * 终端列表中单台星舰的展示快照。
     */
    public record ShipRow(
            UUID shipId,
            String formId,
            String customName,
            String ownerName,
            boolean isMine,
            String classLetter,
            ResourceLocation dimensionId,
            int x,
            int y,
            int z,
            ShipStatus status,
            int moduleCount,
            int cargoUsed
    ) {
        public ShipRow {
            Objects.requireNonNull(shipId, "shipId");
            formId = clampText(formId == null ? "" : formId, MAX_FORM_ID_LENGTH);
            customName = clampText(customName == null ? "" : customName, MAX_TEXT_LENGTH);
            ownerName = clampText(ownerName == null ? "" : ownerName, MAX_TEXT_LENGTH);
            classLetter = clampText(classLetter == null ? "" : classLetter, MAX_TEXT_LENGTH);
            Objects.requireNonNull(dimensionId, "dimensionId");
            Objects.requireNonNull(status, "status");
            moduleCount = Math.max(0, moduleCount);
            cargoUsed = Math.max(0, cargoUsed);
        }

        private static ShipRow read(FriendlyByteBuf buf) {
            UUID shipId = buf.readUUID();
            String formId = buf.readUtf(MAX_FORM_ID_LENGTH);
            String customName = buf.readUtf(MAX_TEXT_LENGTH);
            String ownerName = buf.readUtf(MAX_TEXT_LENGTH);
            boolean isMine = buf.readBoolean();
            String classLetter = buf.readUtf(16);
            ResourceLocation dimensionId = readResourceLocation(buf);
            int x = buf.readVarInt();
            int y = buf.readVarInt();
            int z = buf.readVarInt();
            ShipStatus status = ShipStatus.read(buf);
            int moduleCount = Math.max(0, buf.readVarInt());
            int cargoUsed = Math.max(0, buf.readVarInt());
            return new ShipRow(
                    shipId, formId, customName, ownerName, isMine, classLetter,
                    dimensionId, x, y, z, status, moduleCount, cargoUsed
            );
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUUID(shipId);
            buf.writeUtf(formId, MAX_FORM_ID_LENGTH);
            buf.writeUtf(customName, MAX_TEXT_LENGTH);
            buf.writeUtf(ownerName, MAX_TEXT_LENGTH);
            buf.writeBoolean(isMine);
            buf.writeUtf(classLetter, 16);
            buf.writeUtf(dimensionId.toString(), MAX_TEXT_LENGTH);
            buf.writeVarInt(x);
            buf.writeVarInt(y);
            buf.writeVarInt(z);
            status.write(buf);
            buf.writeVarInt(moduleCount);
            buf.writeVarInt(cargoUsed);
        }
    }

    /**
     * S2C：向客户端推送星舰额度与列表快照（普通玩家仅含本人星舰，OP 包含全服星舰）。
     */
    public record Snapshot(
            boolean openScreen,
            boolean viewerIsOp,
            int limit,
            boolean exempt,
            int totalOwned,
            int totalVisible,
            boolean truncated,
            List<ShipRow> ships
    ) implements CustomPacketPayload {
        // Keep zero as the unlimited value used by older servers. A bounded quota can also be zero.
        public static final int ZERO_QUOTA = -1;
        public static final Type<Snapshot> TYPE = new Type<>(UnboundTweaks.id("ship_terminal_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, Snapshot> STREAM_CODEC =
                StreamCodec.ofMember(Snapshot::write, Snapshot::read);

        public Snapshot {
            limit = Math.max(ZERO_QUOTA, limit);
            totalOwned = Math.max(0, totalOwned);
            totalVisible = Math.max(0, totalVisible);
            ships = List.copyOf(Objects.requireNonNull(ships, "ships"));
        }

        public boolean unlimited() {
            return limit == 0;
        }

        public int allowed() {
            return Math.max(0, limit);
        }

        /** 计算当前玩家还可继续建造的星舰数量；无限制或豁免时返回 {@code -1}。 */
        public int remaining() {
            if (exempt || unlimited()) {
                return -1;
            }
            return Math.max(0, allowed() - totalOwned);
        }

        private static Snapshot read(FriendlyByteBuf buf) {
            boolean openScreen = buf.readBoolean();
            boolean viewerIsOp = buf.readBoolean();
            int limit = buf.readVarInt();
            boolean exempt = buf.readBoolean();
            int totalOwned = Math.max(0, buf.readVarInt());
            int totalVisible = Math.max(0, buf.readVarInt());
            boolean truncated = buf.readBoolean();
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_SHIPS) {
                throw new DecoderException("Ship terminal row count out of bounds: " + count);
            }
            List<ShipRow> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rows.add(ShipRow.read(buf));
            }
            return new Snapshot(openScreen, viewerIsOp, limit, exempt, totalOwned, totalVisible, truncated, rows);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(openScreen);
            buf.writeBoolean(viewerIsOp);
            buf.writeVarInt(limit);
            buf.writeBoolean(exempt);
            buf.writeVarInt(totalOwned);
            buf.writeVarInt(totalVisible);
            buf.writeBoolean(truncated);
            buf.writeVarInt(ships.size());
            for (ShipRow row : ships) {
                row.write(buf);
            }
        }

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }

    /**
     * C2S：客户端在终端界面点击“刷新”时向服务端请求最新星舰快照。
     */
    public record Refresh() implements CustomPacketPayload {
        public static final Type<Refresh> TYPE = new Type<>(UnboundTweaks.id("ship_terminal_refresh"));
        public static final StreamCodec<FriendlyByteBuf, Refresh> STREAM_CODEC = StreamCodec.unit(new Refresh());

        @Override
        public Type<Refresh> type() {
            return TYPE;
        }
    }

    private static String clampText(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    private static ResourceLocation readResourceLocation(FriendlyByteBuf buf) {
        String raw = buf.readUtf(MAX_TEXT_LENGTH);
        ResourceLocation parsed = ResourceLocation.tryParse(raw);
        if (parsed == null) {
            throw new DecoderException("Invalid dimension ResourceLocation: " + raw);
        }
        return parsed;
    }
}
