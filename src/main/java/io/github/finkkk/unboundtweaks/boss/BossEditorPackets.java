package io.github.finkkk.unboundtweaks.boss;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type;
import net.minecraft.resources.ResourceLocation;

/**
 * Boss 编辑器客户端与服务端之间的自定义网络负载定义。
 * <p>
 * 编解码阶段即限制条目数、字符串长度和客户端上传数值的有限性，防止恶意超大数据包或非有限浮点注入。
 */
public final class BossEditorPackets {
    static final int MAX_BOSSES = 128;
    static final int MAX_ID_LENGTH = 128;

    private BossEditorPackets() {}

    /**
     * 生命与伤害双值对。
     * <p>
     * 在服务端发往客户端的 {@link BossRow#loaded()} 中，{@code damage} 允许为 {@link Double#NaN}
     * 以表示该 Boss 没有 {@code ATTACK_DAMAGE} 属性；客户端发往服务端的 {@link Save} 则要求双值均有限。
     */
    public record Values(double health, double damage) {
        public static Values of(BossSettings.Multipliers values) {
            Objects.requireNonNull(values, "values");
            return new Values(values.health(), values.damage());
        }

        public BossSettings.Multipliers checked() {
            return new BossSettings.Multipliers(health, damage);
        }

        private static Values readAllowingNaN(FriendlyByteBuf buf) {
            return new Values(buf.readDouble(), buf.readDouble());
        }

        private static Values readFinite(FriendlyByteBuf buf) {
            double health = buf.readDouble();
            double damage = buf.readDouble();
            if (!Double.isFinite(health) || !Double.isFinite(damage)) {
                throw new DecoderException("Multiplier values must be finite");
            }
            return new Values(health, damage);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeDouble(health).writeDouble(damage);
        }
    }

    public record Stat(double base, double min, double max) {
        public boolean available() {
            return Double.isFinite(base);
        }

        public double apply(double multiplier) {
            if (!available() || !Double.isFinite(multiplier)) {
                return Double.NaN;
            }
            return Math.clamp(base * multiplier, min, max);
        }

        private static Stat read(FriendlyByteBuf buf) {
            return new Stat(buf.readDouble(), buf.readDouble(), buf.readDouble());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeDouble(base).writeDouble(min).writeDouble(max);
        }
    }

    public record BossRow(ResourceLocation id, Values individual, Stat health, Stat damage, Values loaded) {
        public BossRow {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(individual, "individual");
            Objects.requireNonNull(health, "health");
            Objects.requireNonNull(damage, "damage");
        }

        private static BossRow read(FriendlyByteBuf buf) {
            return new BossRow(
                    readId(buf),
                    Values.readFinite(buf),
                    Stat.read(buf),
                    Stat.read(buf),
                    buf.readBoolean() ? Values.readAllowingNaN(buf) : null
            );
        }

        private void write(FriendlyByteBuf buf) {
            writeId(buf, id);
            individual.write(buf);
            health.write(buf);
            damage.write(buf);
            buf.writeBoolean(loaded != null);
            if (loaded != null) {
                loaded.write(buf);
            }
        }
    }

    public record Change(ResourceLocation id, Values values) {
        public Change {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(values, "values");
        }

        private static Change read(FriendlyByteBuf buf) {
            return new Change(readId(buf), Values.readFinite(buf));
        }

        private void write(FriendlyByteBuf buf) {
            writeId(buf, id);
            values.write(buf);
        }
    }

    public record Snapshot(UUID token, long revision, Status status, Values global, List<BossRow> bosses)
            implements CustomPacketPayload {
        public Snapshot {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(global, "global");
            bosses = List.copyOf(Objects.requireNonNull(bosses, "bosses"));
        }

        static final Type<Snapshot> TYPE = BossEditorPackets.type("boss_editor_snapshot");
        static final StreamCodec<FriendlyByteBuf, Snapshot> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.token);
                    buf.writeLong(packet.revision);
                    buf.writeEnum(packet.status);
                    packet.global.write(buf);
                    writeList(buf, packet.bosses, BossRow::write);
                },
                buf -> new Snapshot(
                        buf.readUUID(),
                        buf.readLong(),
                        buf.readEnum(Status.class),
                        Values.readFinite(buf),
                        readList(buf, BossRow::read)
                ));

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }

    public record Save(UUID token, long revision, Values global, List<Change> changes)
            implements CustomPacketPayload {
        public Save {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(global, "global");
            changes = List.copyOf(Objects.requireNonNull(changes, "changes"));
        }

        static final Type<Save> TYPE = BossEditorPackets.type("boss_editor_save");
        static final StreamCodec<FriendlyByteBuf, Save> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.token);
                    buf.writeLong(packet.revision);
                    packet.global.write(buf);
                    writeList(buf, packet.changes, Change::write);
                },
                buf -> new Save(
                        buf.readUUID(),
                        buf.readLong(),
                        Values.readFinite(buf),
                        readList(buf, Change::read)
                ));

        @Override
        public Type<Save> type() {
            return TYPE;
        }
    }

    public record Refresh(UUID token) implements CustomPacketPayload {
        public Refresh {
            Objects.requireNonNull(token, "token");
        }

        static final Type<Refresh> TYPE = BossEditorPackets.type("boss_editor_refresh");
        static final StreamCodec<FriendlyByteBuf, Refresh> CODEC =
                StreamCodec.of((buf, packet) -> buf.writeUUID(packet.token), buf -> new Refresh(buf.readUUID()));

        @Override
        public Type<Refresh> type() {
            return TYPE;
        }
    }

    public record Reply(UUID token, Status status) implements CustomPacketPayload {
        public Reply {
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(status, "status");
        }

        static final Type<Reply> TYPE = BossEditorPackets.type("boss_editor_reply");
        static final StreamCodec<FriendlyByteBuf, Reply> CODEC = StreamCodec.of(
                (buf, packet) -> {
                    buf.writeUUID(packet.token);
                    buf.writeEnum(packet.status);
                },
                buf -> new Reply(buf.readUUID(), buf.readEnum(Status.class)));

        @Override
        public Type<Reply> type() {
            return TYPE;
        }
    }

    public enum Status {
        OPEN, SAVED, REFRESHED, STALE, FORBIDDEN, EXPIRED, INVALID, FILE_ERROR, TOO_FAST, CATALOG_LIMIT
    }

    private static <T extends CustomPacketPayload> Type<T> type(String path) {
        return new Type<>(UnboundTweaks.id(path));
    }

    private static ResourceLocation readId(FriendlyByteBuf buf) {
        String encoded = buf.readUtf(MAX_ID_LENGTH);
        ResourceLocation id = ResourceLocation.tryParse(encoded);
        if (id == null || !id.toString().equals(encoded)) {
            throw new DecoderException("Invalid boss ID");
        }
        return id;
    }

    private static void writeId(FriendlyByteBuf buf, ResourceLocation id) {
        buf.writeUtf(id.toString(), MAX_ID_LENGTH);
    }

    private static <T> List<T> readList(FriendlyByteBuf buf, Function<FriendlyByteBuf, T> reader) {
        int size = buf.readVarInt();
        if (size < 0 || size > MAX_BOSSES) {
            throw new DecoderException("Too many boss entries");
        }
        List<T> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            list.add(reader.apply(buf));
        }
        return List.copyOf(list);
    }

    private static <T> void writeList(FriendlyByteBuf buf, List<T> list, BiConsumer<T, FriendlyByteBuf> writer) {
        if (list.size() > MAX_BOSSES) {
            throw new IllegalArgumentException("Too many boss entries");
        }
        buf.writeVarInt(list.size());
        for (T item : list) {
            writer.accept(item, buf);
        }
    }
}
