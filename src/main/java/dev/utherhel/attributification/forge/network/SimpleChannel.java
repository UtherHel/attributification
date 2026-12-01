package dev.utherhel.attributification.forge.network;

//? if neoforge && <1.20.5 {
/*import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlerEvent;
import net.neoforged.neoforge.network.registration.IPayloadRegistrar;

// The part of Forge's SimpleChannel that the Forge payload handler uses, over NeoForge 20.4 payloads:
// every message becomes a payload "<channel path>/<index>" that wraps the message object.
public final class SimpleChannel {

    private final ResourceLocation name;
    private final String version;
    private final List<Message<?>> messages = new ArrayList<>();
    private final Map<Class<?>, Message<?>> byType = new HashMap<>();

    SimpleChannel(ResourceLocation name, String version) {
        this.name = name;
        this.version = version;
    }

    // The direction is required: a message is accepted only on the side it is meant for
    public <T> void registerMessage(
        int index,
        Class<T> type,
        BiConsumer<T, FriendlyByteBuf> encoder,
        Function<FriendlyByteBuf, T> decoder,
        BiConsumer<T, Supplier<NetworkEvent.Context>> handler,
        Optional<NetworkDirection> direction
    ) {
        NetworkDirection flow = direction.orElseThrow(() ->
            new IllegalArgumentException("Message " + type.getName() + " needs a direction"));
        ResourceLocation id = new ResourceLocation(name.getNamespace(), name.getPath() + "/" + index);
        Message<T> message = new Message<>(id, flow, encoder, decoder, handler);
        messages.add(message);
        byType.put(type, message);
    }

    // Registers all messages; call from RegisterPayloadHandlerEvent on the mod event bus
    public void register(RegisterPayloadHandlerEvent event) {
        IPayloadRegistrar registrar = event.registrar(name.getNamespace()).versioned(version).optional();
        for (Message<?> message : messages) {
            message.register(registrar);
        }
    }

    // Sent only if the player's client has the payload's channel (it is optional)
    public <T> void send(PacketDistributor.Target target, T message) {
        Packet<T> packet = wrap(message);
        ServerPlayer player = target.player();
        if (player == null || player.connection == null || !player.connection.isConnected(packet.id())) return;
        net.neoforged.neoforge.network.PacketDistributor.PLAYER.with(player).send(packet);
    }

    // Forge's isRemotePresent: whether the player's client has every server -> client message of this channel
    // (a client without the mod, or with another channel version, has none of them)
    public boolean isRemotePresent(ServerPlayer player) {
        if (player == null || player.connection == null) return false;
        boolean any = false;
        for (Message<?> message : messages) {
            if (message.direction() != NetworkDirection.PLAY_TO_CLIENT) continue;
            if (!player.connection.isConnected(message.id())) return false;
            any = true;
        }
        return any;
    }

    public <T> void sendToServer(T message) {
        net.neoforged.neoforge.network.PacketDistributor.SERVER.noArg().send(wrap(message));
    }

    @SuppressWarnings("unchecked")
    private <T> Packet<T> wrap(T message) {
        Message<T> type = (Message<T>) byType.get(message.getClass());
        if (type == null) throw new IllegalArgumentException("Unregistered message " + message.getClass().getName());
        return new Packet<>(type, message);
    }

    record Packet<T>(Message<T> message, T value) implements CustomPacketPayload {
        @Override
        public void write(FriendlyByteBuf buf) {
            message.encoder().accept(value, buf);
        }

        @Override
        public ResourceLocation id() {
            return message.id();
        }
    }

    record Message<T>(
        ResourceLocation id,
        NetworkDirection direction,
        BiConsumer<T, FriendlyByteBuf> encoder,
        Function<FriendlyByteBuf, T> decoder,
        BiConsumer<T, Supplier<NetworkEvent.Context>> handler
    ) {
        void register(IPayloadRegistrar registrar) {
            // A handler only for the side the message goes to: the other side rejects it
            registrar.<Packet<T>>play(
                id,
                buf -> new Packet<>(this, decoder.apply(buf)),
                builder -> {
                    if (direction == NetworkDirection.PLAY_TO_CLIENT) {
                        builder.client(this::handle);
                    } else {
                        builder.server(this::handle);
                    }
                }
            );
        }

        private void handle(Packet<T> packet, net.neoforged.neoforge.network.handling.PlayPayloadContext context) {
            NetworkEvent.Context ctx = new NetworkEvent.Context(context);
            handler.accept(packet.value(), () -> ctx);
        }
    }
}
*///?}
