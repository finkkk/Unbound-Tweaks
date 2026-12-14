package io.github.finkkk.unboundtweaks.space;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * 太空站管理终端在服务端与客户端之间的自定义网络负载定义。
 * <p>
 * 敏感字段（地面轨道发射器坐标）由服务端按观察者身份（站主、团队成员或 OP）严格脱敏后再写入数据包，
 * 未授权客户端收到的负载中不包含任何他人地表基地坐标。
 */
public final class StationTerminalPackets {
    static final int MAX_STATIONS = 256;
    static final int MAX_TEXT_LENGTH = 128;
    static final int MAX_REASONS = 16;

    private StationTerminalPackets() {}

    public enum StationStatus {
        DISMANTLING(0, "dismantling", 0xffff9c96),
        BUILDING(1, "building", 0xffffd67a),
        ACTIVE(2, "active", 0xff9ae69a);

        private final int sortPriority;
        private final String translationSuffix;
        private final int color;

        StationStatus(int sortPriority, String translationSuffix, int color) {
            this.sortPriority = sortPriority;
            this.translationSuffix = translationSuffix;
            this.color = color;
        }

        public int sortPriority() {
            return sortPriority;
        }

        public String translationKey() {
            return "unboundtweaks.station_terminal.status." + translationSuffix;
        }

        public int color() {
            return color;
        }

        private static StationStatus read(FriendlyByteBuf buf) {
            int ordinal = buf.readVarInt();
            StationStatus[] values = values();
            if (ordinal < 0 || ordinal >= values.length) {
                throw new DecoderException("Invalid StationStatus ordinal: " + ordinal);
            }
            return values[ordinal];
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(ordinal());
        }
    }

    /**
     * 单座空间站的终端展示快照。
     */
    public record StationRow(
            String stationId,
            String bodyId,
            int slot,
            int bodySlotsUsed,
            int bodySlotsTotal,
            String title,
            String ownerName,
            boolean isOwner,
            boolean isMember,
            int level,
            int moduleCount,
            int maxModules,
            int teamCount,
            int hangarCount,
            ResourceLocation spaceDimensionId,
            int spaceX,
            int spaceY,
            int spaceZ,
            StationStatus status,
            boolean emitterVisible,
            boolean hasEmitter,
            ResourceLocation emitterDimensionId,
            int emitterX,
            int emitterY,
            int emitterZ,
            boolean leaseEnabled,
            long leaseRemainingMillis,
            long leaseExpiresAtMillis
    ) {
        public StationRow {
            stationId = clampText(stationId == null ? "" : stationId);
            bodyId = clampText(bodyId == null ? "" : bodyId);
            slot = Math.max(0, slot);
            bodySlotsUsed = Math.max(0, bodySlotsUsed);
            bodySlotsTotal = Math.max(0, bodySlotsTotal);
            title = clampText(title == null ? "" : title);
            ownerName = clampText(ownerName == null ? "" : ownerName);
            level = Math.max(1, level);
            moduleCount = Math.max(0, moduleCount);
            maxModules = Math.max(0, maxModules);
            teamCount = Math.max(1, teamCount);
            hangarCount = Math.max(0, hangarCount);
            Objects.requireNonNull(spaceDimensionId, "spaceDimensionId");
            Objects.requireNonNull(status, "status");
            if (!emitterVisible) {
                // 二次防线：无权查看时强制归零，杜绝任何构造路径泄漏地面发射器坐标。
                hasEmitter = false;
                emitterDimensionId = ResourceLocation.withDefaultNamespace("overworld");
                emitterX = 0;
                emitterY = 0;
                emitterZ = 0;
            } else {
                Objects.requireNonNull(emitterDimensionId, "emitterDimensionId");
                if (!hasEmitter) {
                    emitterX = 0;
                    emitterY = 0;
                    emitterZ = 0;
                }
            }
            if (!leaseEnabled) {
                leaseRemainingMillis = 0L;
                leaseExpiresAtMillis = 0L;
            } else {
                leaseRemainingMillis = Math.max(0L, leaseRemainingMillis);
                leaseExpiresAtMillis = Math.max(0L, leaseExpiresAtMillis);
            }
        }

        private static StationRow read(FriendlyByteBuf buf) {
            String stationId = buf.readUtf(MAX_TEXT_LENGTH);
            String bodyId = buf.readUtf(MAX_TEXT_LENGTH);
            int slot = Math.max(0, buf.readVarInt());
            int bodySlotsUsed = Math.max(0, buf.readVarInt());
            int bodySlotsTotal = Math.max(0, buf.readVarInt());
            String title = buf.readUtf(MAX_TEXT_LENGTH);
            String ownerName = buf.readUtf(MAX_TEXT_LENGTH);
            boolean isOwner = buf.readBoolean();
            boolean isMember = buf.readBoolean();
            int level = Math.max(1, buf.readVarInt());
            int moduleCount = Math.max(0, buf.readVarInt());
            int maxModules = Math.max(0, buf.readVarInt());
            int teamCount = Math.max(1, buf.readVarInt());
            int hangarCount = Math.max(0, buf.readVarInt());
            ResourceLocation spaceDimensionId = readResourceLocation(buf);
            int spaceX = buf.readVarInt();
            int spaceY = buf.readVarInt();
            int spaceZ = buf.readVarInt();
            StationStatus status = StationStatus.read(buf);
            boolean emitterVisible = buf.readBoolean();
            boolean hasEmitter = emitterVisible && buf.readBoolean();
            ResourceLocation emitterDimensionId = hasEmitter
                    ? readResourceLocation(buf)
                    : ResourceLocation.withDefaultNamespace("overworld");
            int emitterX = hasEmitter ? buf.readVarInt() : 0;
            int emitterY = hasEmitter ? buf.readVarInt() : 0;
            int emitterZ = hasEmitter ? buf.readVarInt() : 0;
            boolean leaseEnabled = buf.readBoolean();
            long leaseRemainingMillis = leaseEnabled ? Math.max(0L, buf.readVarLong()) : 0L;
            long leaseExpiresAtMillis = leaseEnabled ? Math.max(0L, buf.readVarLong()) : 0L;
            return new StationRow(
                    stationId, bodyId, slot, bodySlotsUsed, bodySlotsTotal,
                    title, ownerName, isOwner, isMember,
                    level, moduleCount, maxModules, teamCount, hangarCount,
                    spaceDimensionId, spaceX, spaceY, spaceZ, status,
                    emitterVisible, hasEmitter, emitterDimensionId, emitterX, emitterY, emitterZ,
                    leaseEnabled, leaseRemainingMillis, leaseExpiresAtMillis
            );
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(stationId, MAX_TEXT_LENGTH);
            buf.writeUtf(bodyId, MAX_TEXT_LENGTH);
            buf.writeVarInt(slot);
            buf.writeVarInt(bodySlotsUsed);
            buf.writeVarInt(bodySlotsTotal);
            buf.writeUtf(title, MAX_TEXT_LENGTH);
            buf.writeUtf(ownerName, MAX_TEXT_LENGTH);
            buf.writeBoolean(isOwner);
            buf.writeBoolean(isMember);
            buf.writeVarInt(level);
            buf.writeVarInt(moduleCount);
            buf.writeVarInt(maxModules);
            buf.writeVarInt(teamCount);
            buf.writeVarInt(hangarCount);
            buf.writeUtf(spaceDimensionId.toString(), MAX_TEXT_LENGTH);
            buf.writeVarInt(spaceX);
            buf.writeVarInt(spaceY);
            buf.writeVarInt(spaceZ);
            status.write(buf);
            buf.writeBoolean(emitterVisible);
            if (emitterVisible) {
                buf.writeBoolean(hasEmitter);
                if (hasEmitter) {
                    buf.writeUtf(emitterDimensionId.toString(), MAX_TEXT_LENGTH);
                    buf.writeVarInt(emitterX);
                    buf.writeVarInt(emitterY);
                    buf.writeVarInt(emitterZ);
                }
            }
            buf.writeBoolean(leaseEnabled);
            if (leaseEnabled) {
                buf.writeVarLong(leaseRemainingMillis);
                buf.writeVarLong(leaseExpiresAtMillis);
            }
        }
    }

    /**
     * S2C：向客户端推送全服太空站公开快照（含针对当前观察者脱敏后的地面发射器字段）。
     */
    public record Snapshot(
            boolean openScreen,
            boolean viewerIsOp,
            int totalStations,
            int myStations,
            boolean truncated,
            List<StationRow> stations
    ) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(UnboundTweaks.id("station_terminal_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, Snapshot> STREAM_CODEC =
                StreamCodec.ofMember(Snapshot::write, Snapshot::read);

        public Snapshot {
            totalStations = Math.max(0, totalStations);
            myStations = Math.max(0, myStations);
            stations = List.copyOf(Objects.requireNonNull(stations, "stations"));
        }

        private static Snapshot read(FriendlyByteBuf buf) {
            boolean openScreen = buf.readBoolean();
            boolean viewerIsOp = buf.readBoolean();
            int totalStations = Math.max(0, buf.readVarInt());
            int myStations = Math.max(0, buf.readVarInt());
            boolean truncated = buf.readBoolean();
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_STATIONS) {
                throw new DecoderException("Station terminal row count out of bounds: " + count);
            }
            List<StationRow> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rows.add(StationRow.read(buf));
            }
            return new Snapshot(openScreen, viewerIsOp, totalStations, myStations, truncated, rows);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeBoolean(openScreen);
            buf.writeBoolean(viewerIsOp);
            buf.writeVarInt(totalStations);
            buf.writeVarInt(myStations);
            buf.writeBoolean(truncated);
            buf.writeVarInt(stations.size());
            for (StationRow row : stations) {
                row.write(buf);
            }
        }

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }

    /**
     * C2S：客户端点击“刷新”时向服务端请求最新太空站快照。
     */
    public record Refresh() implements CustomPacketPayload {
        public static final Type<Refresh> TYPE = new Type<>(UnboundTweaks.id("station_terminal_refresh"));
        public static final StreamCodec<FriendlyByteBuf, Refresh> STREAM_CODEC = StreamCodec.unit(new Refresh());

        @Override
        public Type<Refresh> type() {
            return TYPE;
        }
    }

    /**
     * 远程删除请求的阶段性/终态反馈类型。
     */
    public enum DeletePhase {
        STARTED,
        WARNINGS,
        SUCCEEDED,
        BLOCKED,
        FAILED;

        private static DeletePhase read(FriendlyByteBuf buf) {
            int ordinal = buf.readVarInt();
            DeletePhase[] values = values();
            if (ordinal < 0 || ordinal >= values.length) {
                throw new DecoderException("Invalid DeletePhase ordinal: " + ordinal);
            }
            return values[ordinal];
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(ordinal());
        }
    }

    /**
     * C2S：OP 客户端在太空站管理终端中确认远程删除某座空间站。
     *
     * @param stationId     目标空间站唯一 ID
     * @param forceWarnings 为 {@code true} 时忽略仅属于警告级别的结构差异（缺失蓝图方块、玩家放置外来方块）并直接清除
     */
    public record DeleteRequest(String stationId, boolean forceWarnings) implements CustomPacketPayload {
        public static final Type<DeleteRequest> TYPE = new Type<>(UnboundTweaks.id("station_terminal_delete"));
        public static final StreamCodec<FriendlyByteBuf, DeleteRequest> STREAM_CODEC =
                StreamCodec.ofMember(DeleteRequest::write, DeleteRequest::read);

        public DeleteRequest(String stationId) {
            this(stationId, false);
        }

        public DeleteRequest {
            stationId = clampText(stationId == null ? "" : stationId.trim());
        }

        private static DeleteRequest read(FriendlyByteBuf buf) {
            return new DeleteRequest(buf.readUtf(MAX_TEXT_LENGTH), buf.readBoolean());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(stationId, MAX_TEXT_LENGTH);
            buf.writeBoolean(forceWarnings);
        }

        @Override
        public Type<DeleteRequest> type() {
            return TYPE;
        }
    }

    /**
     * S2C：服务端向 OP 客户端回传远程删除的进度、成功结果或全部校验阻碍原因。
     */
    public record DeleteFeedback(
            String stationId,
            DeletePhase phase,
            Component summary,
            List<Component> reasons
    ) implements CustomPacketPayload {
        public static final Type<DeleteFeedback> TYPE = new Type<>(UnboundTweaks.id("station_terminal_delete_feedback"));
        public static final StreamCodec<RegistryFriendlyByteBuf, DeleteFeedback> STREAM_CODEC =
                StreamCodec.ofMember(DeleteFeedback::write, DeleteFeedback::read);

        public DeleteFeedback {
            stationId = clampText(stationId == null ? "" : stationId.trim());
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(summary, "summary");
            List<Component> safe = Objects.requireNonNull(reasons, "reasons");
            reasons = safe.size() > MAX_REASONS ? List.copyOf(safe.subList(0, MAX_REASONS)) : List.copyOf(safe);
        }

        private static DeleteFeedback read(RegistryFriendlyByteBuf buf) {
            String stationId = buf.readUtf(MAX_TEXT_LENGTH);
            DeletePhase phase = DeletePhase.read(buf);
            Component summary = ComponentSerialization.STREAM_CODEC.decode(buf);
            int count = buf.readVarInt();
            if (count < 0 || count > MAX_REASONS) {
                throw new DecoderException("DeleteFeedback reason count out of bounds: " + count);
            }
            List<Component> reasons = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                reasons.add(ComponentSerialization.STREAM_CODEC.decode(buf));
            }
            return new DeleteFeedback(stationId, phase, summary, reasons);
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUtf(stationId, MAX_TEXT_LENGTH);
            phase.write(buf);
            ComponentSerialization.STREAM_CODEC.encode(buf, summary);
            buf.writeVarInt(reasons.size());
            for (Component reason : reasons) {
                ComponentSerialization.STREAM_CODEC.encode(buf, reason);
            }
        }

        @Override
        public Type<DeleteFeedback> type() {
            return TYPE;
        }
    }

    /**
     * C2S：客户端在太空站管理终端中点击「续期」按钮，消耗背包里的 1 张空间站续期许可为指定站点续期。
     */
    public record RenewRequest(String stationId) implements CustomPacketPayload {
        public static final Type<RenewRequest> TYPE = new Type<>(UnboundTweaks.id("station_terminal_renew"));
        public static final StreamCodec<FriendlyByteBuf, RenewRequest> STREAM_CODEC =
                StreamCodec.ofMember(RenewRequest::write, RenewRequest::read);

        public RenewRequest {
            stationId = clampText(stationId == null ? "" : stationId.trim());
        }

        private static RenewRequest read(FriendlyByteBuf buf) {
            return new RenewRequest(buf.readUtf(MAX_TEXT_LENGTH));
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(stationId, MAX_TEXT_LENGTH);
        }

        @Override
        public Type<RenewRequest> type() {
            return TYPE;
        }
    }

    private static String clampText(String text) {
        return text.length() <= MAX_TEXT_LENGTH ? text : text.substring(0, MAX_TEXT_LENGTH);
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
