package io.github.finkkk.unboundtweaks.space.physics;

import io.github.finkkk.unboundtweaks.UnboundTweaks;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class PhysicsFlightPayloads {
    private static final int MAX_BODY_ID_LENGTH = 128;
    private static Consumer<Begin> beginHandler = packet -> {};
    private static Consumer<Cancel> cancelHandler = packet -> {};

    private PhysicsFlightPayloads() {}

    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(Begin.TYPE, Begin.CODEC,
                (packet, context) -> context.enqueueWork(() -> beginHandler.accept(packet)));
        registrar.playToClient(Cancel.TYPE, Cancel.CODEC,
                (packet, context) -> context.enqueueWork(() -> cancelHandler.accept(packet)));
    }

    public static void setClientHandlers(Consumer<Begin> begin, Consumer<Cancel> cancel) {
        beginHandler = begin;
        cancelHandler = cancel;
    }

    public record Begin(UUID id, String bodyId, Component bodyName, ResourceLocation space,
                        boolean reentry) implements CustomPacketPayload {
        public static final Type<Begin> TYPE = new Type<>(UnboundTweaks.id("physics_flight_begin"));
        private static final StreamCodec<RegistryFriendlyByteBuf, Begin> CODEC =
                CustomPacketPayload.codec(Begin::write, Begin::read);

        private static Begin read(RegistryFriendlyByteBuf buf) {
            return new Begin(buf.readUUID(), buf.readUtf(MAX_BODY_ID_LENGTH), ComponentSerialization.STREAM_CODEC.decode(buf),
                    buf.readResourceLocation(), buf.readBoolean());
        }

        private void write(RegistryFriendlyByteBuf buf) {
            buf.writeUUID(id);
            buf.writeUtf(bodyId, MAX_BODY_ID_LENGTH);
            ComponentSerialization.STREAM_CODEC.encode(buf, bodyName);
            buf.writeResourceLocation(space);
            buf.writeBoolean(reentry);
        }

        @Override
        public Type<Begin> type() {
            return TYPE;
        }
    }

    public record Cancel(UUID id) implements CustomPacketPayload {
        public static final Type<Cancel> TYPE = new Type<>(UnboundTweaks.id("physics_flight_cancel"));
        private static final StreamCodec<ByteBuf, Cancel> CODEC = UUIDUtil.STREAM_CODEC.map(Cancel::new, Cancel::id);

        @Override
        public Type<Cancel> type() {
            return TYPE;
        }
    }
}
