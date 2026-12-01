package dev.utherhel.attributification.fabric.gui;

//? if fabric && >=1.20.5 {
import dev.utherhel.attributification.attribute.MappingSync;
import dev.utherhel.attributification.gui.MappingFileNames;
import dev.utherhel.attributification.gui.MappingFileService;
import dev.utherhel.attributification.gui.network.AdminGate;
import dev.utherhel.attributification.gui.network.AttributesListPayload;
import dev.utherhel.attributification.gui.network.ConvertLegacyMappingsPayload;
import dev.utherhel.attributification.gui.network.DeleteMappingFilePayload;
import dev.utherhel.attributification.gui.network.LegacyMappingsFoundPayload;
import dev.utherhel.attributification.gui.network.MappingFileContentPayload;
import dev.utherhel.attributification.gui.network.MappingFilesListPayload;
import dev.utherhel.attributification.gui.network.MappingOpResultPayload;
import dev.utherhel.attributification.gui.network.OpenGuiPayload;
import dev.utherhel.attributification.gui.network.RequestAttributesListPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFileContentPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFilesPayload;
import dev.utherhel.attributification.gui.network.SaveMappingFilePayload;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Fabric side of the mapping editor's packets: registers them, checks {@link AdminGate} and hands every
 * request to {@link MappingFileService}, answering each save, delete, convert and read (refusals included)
 * with a {@link MappingOpResultPayload}.
 */
public final class AttributificationFabricPayloadHandler {

    private static volatile MinecraftServer currentServer;

    private static PayloadTypeRegistry<RegistryFriendlyByteBuf> s2c() {
        //? if >=26.1 {
        /*return PayloadTypeRegistry.clientboundPlay();
        *///?} else {
        return PayloadTypeRegistry.playS2C();
        //?}
    }

    private static PayloadTypeRegistry<RegistryFriendlyByteBuf> c2s() {
        //? if >=26.1 {
        /*return PayloadTypeRegistry.serverboundPlay();
        *///?} else {
        return PayloadTypeRegistry.playC2S();
        //?}
    }

    /** A request, run on the server thread. */
    private interface Handler<T> {
        void handle(T payload, ServerPlayer player, MinecraftServer server);
    }

    private static <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Handler<T> handler) {
        ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) -> {
            MinecraftServer server = context.server();
            ServerPlayer player = context.player();
            server.execute(() -> handler.handle(payload, player, server));
        });
    }

    public static void register() {
        s2c().register(OpenGuiPayload.ID, OpenGuiPayload.CODEC);
        c2s().register(RequestMappingFilesPayload.ID, RequestMappingFilesPayload.CODEC);
        s2c().register(MappingFilesListPayload.ID, MappingFilesListPayload.CODEC);
        c2s().register(RequestMappingFileContentPayload.ID, RequestMappingFileContentPayload.CODEC);
        s2c().register(MappingFileContentPayload.ID, MappingFileContentPayload.CODEC);
        c2s().register(SaveMappingFilePayload.ID, SaveMappingFilePayload.CODEC);
        c2s().register(DeleteMappingFilePayload.ID, DeleteMappingFilePayload.CODEC);
        s2c().register(AttributesListPayload.ID, AttributesListPayload.CODEC);
        c2s().register(RequestAttributesListPayload.ID, RequestAttributesListPayload.CODEC);
        s2c().register(LegacyMappingsFoundPayload.ID, LegacyMappingsFoundPayload.CODEC);
        c2s().register(ConvertLegacyMappingsPayload.ID, ConvertLegacyMappingsPayload.CODEC);
        s2c().register(MappingOpResultPayload.ID, MappingOpResultPayload.CODEC);
        s2c().register(SyncMappingsPayload.ID, SyncMappingsPayload.CODEC);

        // The server's mappings go to every player who joins, and to all of them after every reload
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            currentServer = server;
            sendSync(handler.player, MappingSync.payload());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> currentServer = null);
        MappingSync.broadcaster = payload -> {
            MinecraftServer server = currentServer;
            if (server == null) return;
            server.execute(() -> {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    sendSync(player, payload);
                }
            });
        };

        receive(RequestMappingFilesPayload.ID, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, "")) return;
            ServerPlayNetworking.send(player, new MappingFilesListPayload(MappingFileService.listFiles(server)));
        });

        receive(RequestMappingFileContentPayload.ID, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, payload.fileName())) return;
            MappingFileService.Read read = MappingFileService.read(server, payload.fileName());
            MappingFileService.Result result = read.result();
            if (result.ok()) {
                ServerPlayNetworking.send(player, new MappingFileContentPayload(result.fileId(), read.content()));
            } else if (result.status() == MappingFileService.Status.NOT_FOUND) {
                // A file that does not exist yet opens as an empty one
                ServerPlayNetworking.send(player, new MappingFileContentPayload(result.fileId(), MappingFileService.EMPTY_FILE));
                result = MappingFileService.ok(result.fileId(), "");
            }
            sendResult(player, MappingOpResultPayload.OP_READ, result);
        });

        receive(SaveMappingFilePayload.ID, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_SAVE, payload.fileName())) return;
            MappingFileService.Result result = MappingFileService.saveCompressed(server, payload.fileName(), payload.compressedJson());
            sendResult(player, MappingOpResultPayload.OP_SAVE, result);
            if (result.ok()) sendFileList(player, server);
        });

        receive(DeleteMappingFilePayload.ID, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_DELETE, payload.fileName())) return;
            MappingFileService.Result result = MappingFileService.delete(server, payload.fileName());
            sendResult(player, MappingOpResultPayload.OP_DELETE, result);
            if (result.ok()) sendFileList(player, server);
        });

        receive(RequestAttributesListPayload.ID, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, "")) return;
            List<String> attributes = BuiltInRegistries.ATTRIBUTE.keySet()
                .stream()
                .map(ResourceLocation::toString)
                .sorted()
                .toList();
            ServerPlayNetworking.send(player, new AttributesListPayload(attributes));
            ServerPlayNetworking.send(player, new LegacyMappingsFoundPayload(MappingFileService.countLegacy(configDir())));
        });

        receive(ConvertLegacyMappingsPayload.ID, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_CONVERT, "")) return;
            MappingFileService.Result result = MappingFileService.convertLegacy(server, configDir());
            sendResult(player, MappingOpResultPayload.OP_CONVERT, result);
            // Always, also 0: the editor hides the convert button once nothing is left
            ServerPlayNetworking.send(player, new LegacyMappingsFoundPayload(MappingFileService.countLegacy(configDir())));
            if (result.ok()) sendFileList(player, server);
        });
    }

    /**
     * Whether {@code player}'s client speaks this version of the editor packets (they carry the version in
     * their ids, see {@link dev.utherhel.attributification.gui.network.MappingProtocol}). False for a client
     * without the mod or with a different version: the editor must not be opened for it.
     */
    public static boolean canUseEditor(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, OpenGuiPayload.ID)
            && ServerPlayNetworking.canSend(player, MappingOpResultPayload.ID);
    }

    /**
     * No longer needed: the handlers use the server's current resource manager. Kept only because the
     * reload listener in {@code AttributificationFabric} still calls it.
     */
    public static void setResourceManager(ResourceManager manager) {
    }

    private static Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    private static boolean allowed(ServerPlayer player, String op, String fileId) {
        if (AdminGate.isAllowed(player)) return true;
        sendResult(player, op, safeId(fileId), false, MappingFileService.KEY_NO_PERMISSION);
        return false;
    }

    private static boolean allowedWrite(ServerPlayer player, String op, String fileId) {
        if (!allowed(player, op, fileId)) return false;
        if (MappingFileService.tryAcquireWrite(player)) return true;
        sendResult(player, op, MappingFileService.fail(MappingFileService.Status.RATE_LIMITED, safeId(fileId)));
        return false;
    }

    /** The id to echo back: the valid form of what the client sent, or "" when it is not a valid id. */
    private static String safeId(String raw) {
        String id = MappingFileNames.toValidId(raw);
        return id == null ? "" : id;
    }

    private static void sendResult(ServerPlayer player, String op, MappingFileService.Result result) {
        sendResult(player, op, result.fileId(), result.ok(), result.messageKey());
    }

    private static void sendResult(ServerPlayer player, String op, String fileId, boolean ok, String messageKey) {
        ServerPlayNetworking.send(player, new MappingOpResultPayload(op, fileId, ok, messageKey));
    }

    private static void sendFileList(ServerPlayer player, MinecraftServer server) {
        ServerPlayNetworking.send(player, new MappingFilesListPayload(MappingFileService.listFiles(server)));
    }

    private static void sendSync(ServerPlayer player, SyncMappingsPayload payload) {
        if (ServerPlayNetworking.canSend(player, SyncMappingsPayload.ID)) {
            ServerPlayNetworking.send(player, payload);
        }
    }

    private AttributificationFabricPayloadHandler() {}
}
//?}
//? if fabric && <1.20.5 {
/*import dev.utherhel.attributification.attribute.MappingSync;
import dev.utherhel.attributification.gui.MappingFileNames;
import dev.utherhel.attributification.gui.MappingFileService;
import dev.utherhel.attributification.gui.network.AdminGate;
import dev.utherhel.attributification.gui.network.AttributesListPayload;
import dev.utherhel.attributification.gui.network.ConvertLegacyMappingsPayload;
import dev.utherhel.attributification.gui.network.DeleteMappingFilePayload;
import dev.utherhel.attributification.gui.network.LegacyMappingsFoundPayload;
import dev.utherhel.attributification.gui.network.MappingFileContentPayload;
import dev.utherhel.attributification.gui.network.MappingFilesListPayload;
import dev.utherhel.attributification.gui.network.MappingOpResultPayload;
import dev.utherhel.attributification.gui.network.OpenGuiPayload;
import dev.utherhel.attributification.gui.network.RequestAttributesListPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFileContentPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFilesPayload;
import dev.utherhel.attributification.gui.network.SaveMappingFilePayload;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.S2CPlayChannelEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/^*
 * Fabric side of the mapping editor's packets: checks {@link AdminGate} and hands every request to
 * {@link MappingFileService}, answering each save, delete, convert and read (refusals included) with a
 * {@link MappingOpResultPayload}.
 ^/
public final class AttributificationFabricPayloadHandler {

    private static volatile MinecraftServer currentServer;

    /^* A request, run on the server thread. ^/
    private interface Handler<T> {
        void handle(T payload, ServerPlayer player, MinecraftServer server);
    }

    private static <T> void receive(ResourceLocation id, java.util.function.Function<FriendlyByteBuf, T> decoder, Handler<T> handler) {
        ServerPlayNetworking.registerGlobalReceiver(id, (server, player, connection, buf, responseSender) -> {
            T payload = decoder.apply(buf);
            server.execute(() -> handler.handle(payload, player, server));
        });
    }

    public static void register() {
        registerSync();

        receive(RequestMappingFilesPayload.ID, RequestMappingFilesPayload::decode, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, "")) return;
            send(player, MappingFilesListPayload.ID, new MappingFilesListPayload(MappingFileService.listFiles(server))::encode);
        });

        receive(RequestMappingFileContentPayload.ID, RequestMappingFileContentPayload::decode, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, payload.fileName())) return;
            MappingFileService.Read read = MappingFileService.read(server, payload.fileName());
            MappingFileService.Result result = read.result();
            if (result.ok()) {
                send(player, MappingFileContentPayload.ID, new MappingFileContentPayload(result.fileId(), read.content())::encode);
            } else if (result.status() == MappingFileService.Status.NOT_FOUND) {
                // A file that does not exist yet opens as an empty one
                send(player, MappingFileContentPayload.ID,
                    new MappingFileContentPayload(result.fileId(), MappingFileService.EMPTY_FILE)::encode);
                result = MappingFileService.ok(result.fileId(), "");
            }
            sendResult(player, MappingOpResultPayload.OP_READ, result);
        });

        receive(SaveMappingFilePayload.ID, SaveMappingFilePayload::decode, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_SAVE, payload.fileName())) return;
            MappingFileService.Result result = MappingFileService.saveCompressed(server, payload.fileName(), payload.compressedJson());
            sendResult(player, MappingOpResultPayload.OP_SAVE, result);
            if (result.ok()) sendFileList(player, server);
        });

        receive(DeleteMappingFilePayload.ID, DeleteMappingFilePayload::decode, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_DELETE, payload.fileName())) return;
            MappingFileService.Result result = MappingFileService.delete(server, payload.fileName());
            sendResult(player, MappingOpResultPayload.OP_DELETE, result);
            if (result.ok()) sendFileList(player, server);
        });

        receive(RequestAttributesListPayload.ID, RequestAttributesListPayload::decode, (payload, player, server) -> {
            if (!allowed(player, MappingOpResultPayload.OP_READ, "")) return;
            List<String> attributes = BuiltInRegistries.ATTRIBUTE.keySet()
                .stream()
                .map(ResourceLocation::toString)
                .sorted()
                .toList();
            send(player, AttributesListPayload.ID, new AttributesListPayload(attributes)::encode);
            send(player, LegacyMappingsFoundPayload.ID, new LegacyMappingsFoundPayload(MappingFileService.countLegacy(configDir()))::encode);
        });

        receive(ConvertLegacyMappingsPayload.ID, ConvertLegacyMappingsPayload::decode, (payload, player, server) -> {
            if (!allowedWrite(player, MappingOpResultPayload.OP_CONVERT, "")) return;
            MappingFileService.Result result = MappingFileService.convertLegacy(server, configDir());
            sendResult(player, MappingOpResultPayload.OP_CONVERT, result);
            // Always, also 0: the editor hides the convert button once nothing is left
            send(player, LegacyMappingsFoundPayload.ID, new LegacyMappingsFoundPayload(MappingFileService.countLegacy(configDir()))::encode);
            if (result.ok()) sendFileList(player, server);
        });
    }

    // The server's mappings to a player once the client registers the channel, and to all after a reload
    private static void registerSync() {
        // Channels the client announced during login are known when it joins; later ones arrive through REGISTER
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            currentServer = server;
            sendSync(handler.player, MappingSync.payload());
        });
        S2CPlayChannelEvents.REGISTER.register((handler, sender, server, channels) -> {
            // The login-time channels fire REGISTER while the connection is still being set up, before the player is
            // in the list and before canSend works (it throws then); JOIN sends to those players
            if (channels.contains(SyncMappingsPayload.ID) && server.getPlayerList().getPlayers().contains(handler.player)) {
                currentServer = server;
                sendSync(handler.player, MappingSync.payload());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> currentServer = null);
        MappingSync.broadcaster = payload -> {
            MinecraftServer server = currentServer;
            if (server == null) return;
            server.execute(() -> {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    sendSync(player, payload);
                }
            });
        };
    }

    /^*
     * Whether {@code player}'s client speaks this version of the editor packets (they carry the version in
     * their ids, see {@link dev.utherhel.attributification.gui.network.MappingProtocol}). False for a client
     * without the mod or with a different version: the editor must not be opened for it.
     ^/
    public static boolean canUseEditor(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, OpenGuiPayload.ID)
            && ServerPlayNetworking.canSend(player, MappingOpResultPayload.ID);
    }

    private static Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    private static boolean allowed(ServerPlayer player, String op, String fileId) {
        if (AdminGate.isAllowed(player)) return true;
        sendResult(player, op, safeId(fileId), false, MappingFileService.KEY_NO_PERMISSION);
        return false;
    }

    private static boolean allowedWrite(ServerPlayer player, String op, String fileId) {
        if (!allowed(player, op, fileId)) return false;
        if (MappingFileService.tryAcquireWrite(player)) return true;
        sendResult(player, op, MappingFileService.fail(MappingFileService.Status.RATE_LIMITED, safeId(fileId)));
        return false;
    }

    /^* The id to echo back: the valid form of what the client sent, or "" when it is not a valid id. ^/
    private static String safeId(String raw) {
        String id = MappingFileNames.toValidId(raw);
        return id == null ? "" : id;
    }

    private static void sendResult(ServerPlayer player, String op, MappingFileService.Result result) {
        sendResult(player, op, result.fileId(), result.ok(), result.messageKey());
    }

    private static void sendResult(ServerPlayer player, String op, String fileId, boolean ok, String messageKey) {
        send(player, MappingOpResultPayload.ID, new MappingOpResultPayload(op, fileId, ok, messageKey)::encode);
    }

    private static void sendFileList(ServerPlayer player, MinecraftServer server) {
        send(player, MappingFilesListPayload.ID, new MappingFilesListPayload(MappingFileService.listFiles(server))::encode);
    }

    private static void sendSync(ServerPlayer player, SyncMappingsPayload payload) {
        if (ServerPlayNetworking.canSend(player, SyncMappingsPayload.ID)) {
            send(player, SyncMappingsPayload.ID, payload::encode);
        }
    }

    private static void send(ServerPlayer player, ResourceLocation id, Consumer<FriendlyByteBuf> encoder) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        encoder.accept(buf);
        ServerPlayNetworking.send(player, id, buf);
    }

    private AttributificationFabricPayloadHandler() {}
}
*///?}
