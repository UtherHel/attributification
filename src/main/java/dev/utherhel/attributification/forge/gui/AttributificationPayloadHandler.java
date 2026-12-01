package dev.utherhel.attributification.forge.gui;

//? if forge || (neoforge && <1.20.5) {
/*import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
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
import dev.utherhel.attributification.gui.network.MappingProtocol;
import dev.utherhel.attributification.gui.network.OpenGuiPayload;
import dev.utherhel.attributification.gui.network.RequestAttributesListPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFileContentPayload;
import dev.utherhel.attributification.gui.network.RequestMappingFilesPayload;
import dev.utherhel.attributification.gui.network.SaveMappingFilePayload;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
//? if forge {
/^import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.server.ServerLifecycleHooks;
^///?} else {
// NeoForge 20.4: Forge's SimpleChannel API over NeoForge payloads (forge.network)
import dev.utherhel.attributification.forge.network.NetworkDirection;
import dev.utherhel.attributification.forge.network.NetworkEvent;
import dev.utherhel.attributification.forge.network.NetworkRegistry;
import dev.utherhel.attributification.forge.network.PacketDistributor;
import dev.utherhel.attributification.forge.network.SimpleChannel;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
//?}

/^*
 * The mod's network channel on Forge 1.20.1 and NeoForge 20.4 (Forge's SimpleChannel API).
 * <p>
 * The client-to-server handlers are thin: operator check ({@link AdminGate}), write rate limit,
 * then {@link MappingFileService}, then a {@link MappingOpResultPayload} for the request.
 * A side without the mod may connect (acceptMissingOr), so nothing is sent to a player whose
 * client does not have the channel.
 ^/
public final class AttributificationPayloadHandler {

    // The editor and sync packet version (MappingProtocol), the same number as Fabric's channel ids
    private static final String PROTOCOL_VERSION = String.valueOf(MappingProtocol.VERSION);

    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
        .named(ResourceLocation.tryBuild(Attributifaction.MOD_ID, "main"))
        .clientAcceptedVersions(NetworkRegistry.acceptMissingOr(PROTOCOL_VERSION))
        .serverAcceptedVersions(NetworkRegistry.acceptMissingOr(PROTOCOL_VERSION))
        .networkProtocolVersion(() -> PROTOCOL_VERSION)
        .simpleChannel();

    // Message indices: part of the protocol, never reorder or reuse them
    private static final int MSG_OPEN_GUI = 0;
    private static final int MSG_REQUEST_FILES = 1;
    private static final int MSG_FILES_LIST = 2;
    private static final int MSG_REQUEST_FILE_CONTENT = 3;
    private static final int MSG_FILE_CONTENT = 4;
    private static final int MSG_SAVE_FILE = 5;
    private static final int MSG_DELETE_FILE = 6;
    private static final int MSG_REQUEST_ATTRIBUTES = 7;
    private static final int MSG_ATTRIBUTES_LIST = 8;
    private static final int MSG_LEGACY_FOUND = 9;
    private static final int MSG_SYNC_MAPPINGS = 10;
    private static final int MSG_CONVERT_LEGACY = 11;
    private static final int MSG_OP_RESULT = 12;

    // Operations and message keys: MappingOpResultPayload.OP_* and MappingFileService.KEY_*, the same on every loader
    private static final String OP_READ = MappingOpResultPayload.OP_READ;
    private static final String OP_SAVE = MappingOpResultPayload.OP_SAVE;
    private static final String OP_DELETE = MappingOpResultPayload.OP_DELETE;
    private static final String OP_CONVERT = MappingOpResultPayload.OP_CONVERT;

    // Client-side callbacks (set by AttributificationClientGuiSetup on client only)
    public static Runnable openGuiHandler = () -> {};
    public static Consumer<MappingFilesListPayload> filesListHandler = p -> {};
    public static BiConsumer<String, String> fileContentHandler = (n, c) -> {};
    public static Consumer<List<String>> attributesHandler = a -> {};
    public static Consumer<Integer> legacyCountHandler = c -> {};
    public static Consumer<MappingOpResultPayload> opResultHandler = r -> {};

    // OnDatapackSyncEvent: a player joined (player set) or the data packs were reloaded (player null)
    public static void onDatapackSync(MinecraftServer server, ServerPlayer joined) {
        if (joined != null) {
            sendTo(joined, dev.utherhel.attributification.attribute.MappingSync.payload());
        }
    }

    /^*
     * Sends a message to a player if their client has this channel (a client without the mod
     * does not). Use this for every server → client message.
     ^/
    public static void sendTo(ServerPlayer player, Object message) {
        if (!clientHasChannel(player)) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    /^*
     * Whether {@code player}'s client has this channel in this version: a client without the mod has not, and
     * one with another version is refused at login (acceptMissingOr). The editor must not open otherwise.
     ^/
    public static boolean clientHasChannel(ServerPlayer player) {
        if (player == null || player.connection == null) return false;
        //? if forge {
        /^return CHANNEL.isRemotePresent(player.connection.connection);
        ^///?} else {
        return CHANNEL.isRemotePresent(player);
        //?}
    }

    public static void register() {
        // ── Server → Client ────────────────────────────────────────────

        toClient(MSG_OPEN_GUI, OpenGuiPayload.class, OpenGuiPayload::encode, OpenGuiPayload::decode,
            msg -> openGuiHandler.run());

        toClient(MSG_FILES_LIST, MappingFilesListPayload.class, MappingFilesListPayload::encode, MappingFilesListPayload::decode,
            msg -> filesListHandler.accept(msg));

        toClient(MSG_FILE_CONTENT, MappingFileContentPayload.class, MappingFileContentPayload::encode, MappingFileContentPayload::decode,
            msg -> fileContentHandler.accept(msg.fileName(), msg.jsonContent()));

        toClient(MSG_ATTRIBUTES_LIST, AttributesListPayload.class, AttributesListPayload::encode, AttributesListPayload::decode,
            msg -> attributesHandler.accept(msg.attributes()));

        toClient(MSG_LEGACY_FOUND, LegacyMappingsFoundPayload.class, LegacyMappingsFoundPayload::encode, LegacyMappingsFoundPayload::decode,
            msg -> legacyCountHandler.accept(msg.count()));

        // The server's mappings for client-side values and tooltips (dev.utherhel.attributification.attribute.MappingSync)
        toClient(MSG_SYNC_MAPPINGS, SyncMappingsPayload.class, SyncMappingsPayload::encode, SyncMappingsPayload::decode,
            dev.utherhel.attributification.attribute.MappingSync::apply);

        toClient(MSG_OP_RESULT, MappingOpResultPayload.class, MappingOpResultPayload::encode, MappingOpResultPayload::decode,
            msg -> opResultHandler.accept(msg));

        // After every reload of the mappings, every player gets the new ones
        dev.utherhel.attributification.attribute.MappingSync.broadcaster = payload -> {
            MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
            if (server == null) return;
            server.execute(() -> {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    sendTo(player, payload);
                }
            });
        };

        // ── Client → Server ────────────────────────────────────────────

        toServer(MSG_REQUEST_FILES, RequestMappingFilesPayload.class, RequestMappingFilesPayload::encode, RequestMappingFilesPayload::decode,
            AttributificationPayloadHandler::handleRequestFiles);

        toServer(MSG_REQUEST_FILE_CONTENT, RequestMappingFileContentPayload.class, RequestMappingFileContentPayload::encode, RequestMappingFileContentPayload::decode,
            AttributificationPayloadHandler::handleRequestFileContent);

        toServer(MSG_SAVE_FILE, SaveMappingFilePayload.class, SaveMappingFilePayload::encode, SaveMappingFilePayload::decode,
            AttributificationPayloadHandler::handleSaveFile);

        toServer(MSG_DELETE_FILE, DeleteMappingFilePayload.class, DeleteMappingFilePayload::encode, DeleteMappingFilePayload::decode,
            AttributificationPayloadHandler::handleDeleteFile);

        toServer(MSG_REQUEST_ATTRIBUTES, RequestAttributesListPayload.class, RequestAttributesListPayload::encode, RequestAttributesListPayload::decode,
            AttributificationPayloadHandler::handleRequestAttributes);

        toServer(MSG_CONVERT_LEGACY, ConvertLegacyMappingsPayload.class, ConvertLegacyMappingsPayload::encode, ConvertLegacyMappingsPayload::decode,
            AttributificationPayloadHandler::handleConvertLegacy);
    }

    // ── Requests ────────────────────────────────────────────────────────

    private static void handleRequestFiles(ServerPlayer sender, RequestMappingFilesPayload msg) {
        ServerPlayer player = allowedSender(sender, OP_READ, "");
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        sendFileList(player, server);
    }

    private static void handleRequestFileContent(ServerPlayer sender, RequestMappingFileContentPayload msg) {
        String requested = String.valueOf(msg.fileName());
        ServerPlayer player = allowedSender(sender, OP_READ, requested);
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        String id = MappingFileNames.toValidId(msg.fileName());
        if (id == null) {
            AttributificationLogger.warn("Rejected a mapping editor request for the file '" + MappingFileNames.forLog(requested) + "': expected namespace/name.json with a-z, 0-9, _ and - only");
            sendResult(player, OP_READ, "", false, MappingFileService.KEY_INVALID_NAME);
            return;
        }

        // The world copy wins over the built-in resource. Only a missing file opens as an empty one: a file that
        // is too large or unreadable is refused, since saving an empty editor would replace it
        MappingFileService.Read read = MappingFileService.read(server, id);
        MappingFileService.Result result = read.result();
        if (result.ok()) {
            sendTo(player, new MappingFileContentPayload(id, read.content()));
        } else if (result.status() == MappingFileService.Status.NOT_FOUND) {
            sendTo(player, new MappingFileContentPayload(id, MappingFileService.EMPTY_FILE));
        } else {
            sendResult(player, OP_READ, id, false, result.messageKey());
            return;
        }
        sendResult(player, OP_READ, id, true, "");
    }

    private static void handleSaveFile(ServerPlayer sender, SaveMappingFilePayload msg) {
        String requested = String.valueOf(msg.fileName());
        ServerPlayer player = allowedSender(sender, OP_SAVE, requested);
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        if (!MappingFileService.tryAcquireWrite(player)) {
            reportWrite(player, OP_SAVE, safeId(requested), false, MappingFileService.KEY_RATE_LIMITED);
            return;
        }

        // The file content is unpacked only after the operator check and the rate limit (JsonText)
        MappingFileService.Result result = MappingFileService.saveCompressed(server, msg.fileName(), msg.compressedJson());
        reportWrite(player, OP_SAVE, requested, result);
    }

    private static void handleDeleteFile(ServerPlayer sender, DeleteMappingFilePayload msg) {
        String requested = String.valueOf(msg.fileName());
        ServerPlayer player = allowedSender(sender, OP_DELETE, requested);
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;
        if (!MappingFileService.tryAcquireWrite(player)) {
            reportWrite(player, OP_DELETE, safeId(requested), false, MappingFileService.KEY_RATE_LIMITED);
            return;
        }

        MappingFileService.Result result = MappingFileService.delete(server, msg.fileName());
        reportWrite(player, OP_DELETE, requested, result);
    }

    private static void handleRequestAttributes(ServerPlayer sender, RequestAttributesListPayload msg) {
        ServerPlayer player = allowedSender(sender, OP_READ, "");
        if (player == null) return;

        List<String> attrs = net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.keySet()
            .stream()
            .map(ResourceLocation::toString)
            .sorted()
            .toList();
        sendTo(player, new AttributesListPayload(attrs));

        // Legacy Fzzy Config mappings that can be converted
        int legacyCount = MappingFileService.countLegacy(FMLPaths.CONFIGDIR.get());
        if (legacyCount > 0) {
            sendTo(player, new LegacyMappingsFoundPayload(legacyCount));
        }
    }

    private static void handleConvertLegacy(ServerPlayer sender, ConvertLegacyMappingsPayload msg) {
        ServerPlayer player = allowedSender(sender, OP_CONVERT, "");
        if (player == null) return;
        MinecraftServer server = player.getServer();
        if (server == null) return;

        Path configDir = FMLPaths.CONFIGDIR.get();
        if (!MappingFileService.tryAcquireWrite(player)) {
            reportWrite(player, OP_CONVERT, "", false, MappingFileService.KEY_RATE_LIMITED);
        } else {
            MappingFileService.Result result = MappingFileService.convertLegacy(server, configDir);
            reportWrite(player, OP_CONVERT, "", result);
            if (result.status() == MappingFileService.Status.OK) {
                sendFileList(player, server);
            }
        }
        // Always the count that is left (0 hides the conversion offer)
        sendTo(player, new LegacyMappingsFoundPayload(MappingFileService.countLegacy(configDir)));
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /^*
     * The sender if it is an operator; otherwise answers the request with a
     * {@code no_permission} result (write requests also in chat) and returns null.
     ^/
    private static ServerPlayer allowedSender(ServerPlayer player, String op, String fileId) {
        if (player == null) return null;
        if (AdminGate.isAllowed(player)) return player;
        if (isWrite(op)) {
            reportWrite(player, op, safeId(fileId), false, MappingFileService.KEY_NO_PERMISSION);
        } else {
            sendResult(player, op, safeId(fileId), false, MappingFileService.KEY_NO_PERMISSION);
        }
        return null;
    }

    // The id to echo back: the valid form of what the client sent, or "" when it is not a valid id
    private static String safeId(String raw) {
        String id = MappingFileNames.toValidId(raw);
        return id == null ? "" : id;
    }

    private static boolean isWrite(String op) {
        return OP_SAVE.equals(op) || OP_DELETE.equals(op) || OP_CONVERT.equals(op);
    }

    private static void sendFileList(ServerPlayer player, MinecraftServer server) {
        sendTo(player, new MappingFilesListPayload(MappingFileService.listFiles(server)));
    }

    private static void reportWrite(ServerPlayer player, String op, String requested, MappingFileService.Result result) {
        String fileId = result.fileId() != null ? result.fileId() : requested;
        reportWrite(player, op, fileId, result.status() == MappingFileService.Status.OK, result.messageKey());
    }

    // The result of a write: in chat and to the editor, from the same translation key
    private static void reportWrite(ServerPlayer player, String op, String fileId, boolean ok, String messageKey) {
        player.sendSystemMessage(Component.translatable(messageKey, fileId), false);
        sendResult(player, op, fileId, ok, messageKey);
    }

    private static void sendResult(ServerPlayer player, String op, String fileId, boolean ok, String messageKey) {
        sendTo(player, new MappingOpResultPayload(op, fileId, ok, messageKey));
    }

    // A server → client message, handled on the client's main thread
    private static <T> void toClient(int index, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder,
                                     Function<FriendlyByteBuf, T> decoder, Consumer<T> handler) {
        CHANNEL.registerMessage(index, type, encoder, decoder, (T msg, Supplier<NetworkEvent.Context> ctx) -> {
            NetworkEvent.Context context = ctx.get();
            if (context.getDirection() == NetworkDirection.PLAY_TO_CLIENT) {
                context.enqueueWork(() -> handler.accept(msg));
            }
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    // A client → server request, handled on the server's main thread with its sender
    private static <T> void toServer(int index, Class<T> type, BiConsumer<T, FriendlyByteBuf> encoder,
                                     Function<FriendlyByteBuf, T> decoder, BiConsumer<ServerPlayer, T> handler) {
        CHANNEL.registerMessage(index, type, encoder, decoder, (T msg, Supplier<NetworkEvent.Context> ctx) -> {
            NetworkEvent.Context context = ctx.get();
            if (context.getDirection() == NetworkDirection.PLAY_TO_SERVER) {
                ServerPlayer sender = context.getSender();
                context.enqueueWork(() -> handler.accept(sender, msg));
            }
            context.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    private AttributificationPayloadHandler() {}
}
*///?}
