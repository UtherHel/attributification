package dev.utherhel.attributification.neoforge.gui;

//? if neoforge && >=1.20.5 {
/*import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.gui.MappingFileNames;
import dev.utherhel.attributification.gui.MappingFileService;
import dev.utherhel.attributification.gui.network.*;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/^*
 * Server-side handler for Attributification GUI network payloads.
 * <p>
 * Registers all custom payloads in {@link RegisterPayloadHandlersEvent}. The client-to-server
 * handlers are thin: operator check ({@link AdminGate}), write rate limit, then
 * {@link MappingFileService}, then a {@link MappingOpResultPayload} for the request.
 * <p>
 * The channel is optional, so players without the mod can join; nothing is sent to a player
 * whose connection does not have the payload's channel.
 * <p>
 * Client-bound payloads delegate to static callbacks set by
 * {@link dev.utherhel.attributification.neoforge.client.gui.AttributificationClientGuiSetup}.
 ^/
public final class AttributificationPayloadHandler {

    // Operations and message keys: MappingOpResultPayload.OP_* and MappingFileService.KEY_*, the same on every loader
    private static final String OP_READ = MappingOpResultPayload.OP_READ;
    private static final String OP_SAVE = MappingOpResultPayload.OP_SAVE;
    private static final String OP_DELETE = MappingOpResultPayload.OP_DELETE;
    private static final String OP_CONVERT = MappingOpResultPayload.OP_CONVERT;

    // Client-bound payload callbacks — set by AttributificationClientGuiSetup (client only)
    public static volatile Consumer<OpenGuiPayload> onOpenGui;
    public static volatile Consumer<MappingFilesListPayload> onMappingFilesList;
    public static volatile Consumer<MappingFileContentPayload> onMappingFileContent;
    public static volatile Consumer<AttributesListPayload> onAttributesList;
    public static volatile Consumer<LegacyMappingsFoundPayload> onLegacyMappingsFound;
    public static volatile Consumer<MappingOpResultPayload> onMappingOpResult;

    private AttributificationPayloadHandler() {}

    /^*
     * Registers all custom payloads.
     * Called on both logical sides during mod construction.
     ^/
    @SubscribeEvent
    public static void register(final RegisterPayloadHandlersEvent event) {
        // The editor and sync packet version (MappingProtocol), the same number as Fabric's channel ids.
        // Optional: a client or server without the mod can still connect.
        final var registrar = event
            .registrar(Attributifaction.MOD_ID)
            .versioned(String.valueOf(MappingProtocol.VERSION))
            .optional();

        // ── Server → Client ────────────────────────────────────────────
        // The actual client logic is wired via the static Consumer fields above,
        // set by the client setup.

        registrar.playToClient(
            OpenGuiPayload.ID,
            OpenGuiPayload.CODEC,
            (payload, context) -> deliver(context, onOpenGui, payload)
        );

        registrar.playToClient(
            MappingFilesListPayload.ID,
            MappingFilesListPayload.CODEC,
            (payload, context) -> deliver(context, onMappingFilesList, payload)
        );

        registrar.playToClient(
            MappingFileContentPayload.ID,
            MappingFileContentPayload.CODEC,
            (payload, context) -> deliver(context, onMappingFileContent, payload)
        );

        registrar.playToClient(
            AttributesListPayload.ID,
            AttributesListPayload.CODEC,
            (payload, context) -> deliver(context, onAttributesList, payload)
        );

        registrar.playToClient(
            LegacyMappingsFoundPayload.ID,
            LegacyMappingsFoundPayload.CODEC,
            (payload, context) -> deliver(context, onLegacyMappingsFound, payload)
        );

        registrar.playToClient(
            MappingOpResultPayload.ID,
            MappingOpResultPayload.CODEC,
            (payload, context) -> deliver(context, onMappingOpResult, payload)
        );

        // The server's mappings for client-side values and tooltips (dev.utherhel.attributification.attribute.MappingSync)
        registrar.playToClient(
            SyncMappingsPayload.ID,
            SyncMappingsPayload.CODEC,
            (payload, context) -> runOnMain(context, () ->
                dev.utherhel.attributification.attribute.MappingSync.apply(payload)
            )
        );

        // ── Client → Server ────────────────────────────────────────────

        registrar.playToServer(
            RequestMappingFilesPayload.ID,
            RequestMappingFilesPayload.CODEC,
            AttributificationPayloadHandler::handleRequestMappingFiles
        );

        registrar.playToServer(
            RequestMappingFileContentPayload.ID,
            RequestMappingFileContentPayload.CODEC,
            AttributificationPayloadHandler::handleRequestMappingFileContent
        );

        registrar.playToServer(
            SaveMappingFilePayload.ID,
            SaveMappingFilePayload.CODEC,
            AttributificationPayloadHandler::handleSaveMappingFile
        );

        registrar.playToServer(
            DeleteMappingFilePayload.ID,
            DeleteMappingFilePayload.CODEC,
            AttributificationPayloadHandler::handleDeleteMappingFile
        );

        registrar.playToServer(
            RequestAttributesListPayload.ID,
            RequestAttributesListPayload.CODEC,
            AttributificationPayloadHandler::handleRequestAttributesList
        );

        registrar.playToServer(
            ConvertLegacyMappingsPayload.ID,
            ConvertLegacyMappingsPayload.CODEC,
            AttributificationPayloadHandler::handleConvertLegacyMappings
        );
    }

    /^*
     * Sends a payload to a player if their connection has its channel (the channel is optional,
     * so a player without the mod does not). Use this for every server → client payload.
     ^/
    public static void sendTo(ServerPlayer player, CustomPacketPayload payload) {
        if (player != null && player.connection != null && player.connection.hasChannel(payload)) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    /^*
     * Whether {@code player}'s client speaks this version of the editor packets: a client without the mod or
     * with another channel version (MappingProtocol) has neither channel. The editor must not open otherwise.
     ^/
    public static boolean canUseEditor(ServerPlayer player) {
        return player != null && player.connection != null
            && player.connection.hasChannel(OpenGuiPayload.ID)
            && player.connection.hasChannel(MappingOpResultPayload.ID);
    }

    // ── Request: list the mapping files ─────────────────────────────────

    private static void handleRequestMappingFiles(
        final RequestMappingFilesPayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            ServerPlayer player = allowedSender(context, OP_READ, "");
            if (player == null) return;
            MinecraftServer server = player.level().getServer();
            if (server == null) return;

            sendFileList(player, server);
        });
    }

    // ── Request: read a specific mapping file ───────────────────────────

    private static void handleRequestMappingFileContent(
        final RequestMappingFileContentPayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            String requested = String.valueOf(payload.fileName());
            ServerPlayer player = allowedSender(context, OP_READ, requested);
            if (player == null) return;
            MinecraftServer server = player.level().getServer();
            if (server == null) return;

            String id = MappingFileNames.toValidId(payload.fileName());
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
        });
    }

    // ── Request: save a mapping file ────────────────────────────────────

    private static void handleSaveMappingFile(
        final SaveMappingFilePayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            String requested = String.valueOf(payload.fileName());
            ServerPlayer player = allowedSender(context, OP_SAVE, requested);
            if (player == null) return;
            MinecraftServer server = player.level().getServer();
            if (server == null) return;
            if (!MappingFileService.tryAcquireWrite(player)) {
                reportWrite(player, OP_SAVE, safeId(requested), false, MappingFileService.KEY_RATE_LIMITED);
                return;
            }

            // The file content is unpacked only after the operator check and the rate limit (JsonText)
            MappingFileService.Result result = MappingFileService.saveCompressed(server, payload.fileName(), payload.compressedJson());
            reportWrite(player, OP_SAVE, requested, result);
        });
    }

    // ── Request: delete a mapping file ──────────────────────────────────

    private static void handleDeleteMappingFile(
        final DeleteMappingFilePayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            String requested = String.valueOf(payload.fileName());
            ServerPlayer player = allowedSender(context, OP_DELETE, requested);
            if (player == null) return;
            MinecraftServer server = player.level().getServer();
            if (server == null) return;
            if (!MappingFileService.tryAcquireWrite(player)) {
                reportWrite(player, OP_DELETE, safeId(requested), false, MappingFileService.KEY_RATE_LIMITED);
                return;
            }

            MappingFileService.Result result = MappingFileService.delete(server, payload.fileName());
            reportWrite(player, OP_DELETE, requested, result);
        });
    }

    // ── Request: list all attributes ─────────────────────────────────────

    private static void handleRequestAttributesList(
        final RequestAttributesListPayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            ServerPlayer player = allowedSender(context, OP_READ, "");
            if (player == null) return;

            List<String> attrs =
                net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.keySet()
                    .stream()
                    .map(net.minecraft.resources.ResourceLocation::toString)
                    .sorted()
                    .toList();
            sendTo(player, new AttributesListPayload(attrs));

            // Legacy Fzzy Config mappings that can be converted
            int legacyCount = MappingFileService.countLegacy(configDir());
            if (legacyCount > 0) {
                sendTo(player, new LegacyMappingsFoundPayload(legacyCount));
            }
        });
    }

    // ── Request: convert legacy mappings ────────────────────────────────

    private static void handleConvertLegacyMappings(
        final ConvertLegacyMappingsPayload payload,
        final IPayloadContext context
    ) {
        runOnMain(context, () -> {
            ServerPlayer player = allowedSender(context, OP_CONVERT, "");
            if (player == null) return;
            MinecraftServer server = player.level().getServer();
            if (server == null) return;

            Path configDir = configDir();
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
        });
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /^*
     * The sender if it is an operator; otherwise answers the request with a
     * {@code no_permission} result (write requests also in chat) and returns null.
     ^/
    private static ServerPlayer allowedSender(IPayloadContext context, String op, String fileId) {
        if (!(context.player() instanceof ServerPlayer player)) return null;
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

    private static Path configDir() {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
    }

    // Client side: hands the payload to its callback, if the client setup has set one
    private static <T> void deliver(IPayloadContext context, Consumer<T> callback, T payload) {
        if (callback != null) {
            runOnMain(context, () -> callback.accept(payload));
        }
    }

    /^*
     * Runs the task on the main thread. Since NeoForge 20.5 handlers already run there, so the
     * task runs right away; a failure is logged instead of being lost in the returned future.
     ^/
    private static void runOnMain(IPayloadContext context, Runnable task) {
        context.enqueueWork(task).exceptionally(e -> {
            AttributificationLogger.error("Could not handle a mapping editor or mapping sync packet; please report this with the error below", e);
            return null;
        });
    }
}
*///?}
