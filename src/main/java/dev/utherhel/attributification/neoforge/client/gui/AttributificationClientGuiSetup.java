package dev.utherhel.attributification.neoforge.client.gui;

//? if neoforge && >=1.20.5 {
/*import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.client.gui.MappingsScreen;
import dev.utherhel.attributification.gui.network.*;
import dev.utherhel.attributification.neoforge.gui.AttributificationPayloadHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//? if >=1.21.6 {
/^import net.neoforged.neoforge.client.network.ClientPacketDistributor;
^///?} else {
import net.neoforged.neoforge.network.PacketDistributor;
//?}

/^*
 * Client-side setup that wires network payload callbacks to open the common {@link MappingsScreen}.
 ^/
// NeoForge 20.6 puts subscribers on the game bus unless told otherwise; FMLClientSetupEvent is a mod bus event
//? if >=1.21 {
@EventBusSubscriber(modid = Attributifaction.MOD_ID, value = Dist.CLIENT)
//?} else {
/^@EventBusSubscriber(modid = Attributifaction.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
^///?}
public final class AttributificationClientGuiSetup {

    private static volatile boolean integratedServerRunning;

    private AttributificationClientGuiSetup() {}

    // The channel is optional: a server without the mod does not have it, so nothing is sent there
    private static void sendToServer(CustomPacketPayload payload) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null || !connection.hasChannel(payload)) return;
        //? if >=1.21.6 {
        /^ClientPacketDistributor.sendToServer(payload);
        ^///?} else {
        PacketDistributor.sendToServer(payload);
        //?}
    }

    @SubscribeEvent
    public static void onClientSetup(final FMLClientSetupEvent event) {
        // the server's mappings and the editor's state stop applying when the client leaves the server. In
        // single player the integrated server shares the loaded mappings and still runs (saving) when the
        // client logs out: they are dropped once it has stopped, a remote server's right away
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
            (net.neoforged.neoforge.event.server.ServerStartingEvent e) -> {
                if (!e.getServer().isDedicatedServer()) integratedServerRunning = true;
            }
        );
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
            (net.neoforged.neoforge.event.server.ServerStoppedEvent e) -> {
                if (e.getServer().isDedicatedServer()) return;
                integratedServerRunning = false;
                Minecraft.getInstance().execute(dev.utherhel.attributification.attribute.MappingSync::resetClient);
            }
        );
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
            (net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> {
                if (!integratedServerRunning) dev.utherhel.attributification.attribute.MappingSync.resetClient();
                MappingsScreen.resetClientState();
            }
        );
        event.enqueueWork(() -> {
            // ── Set screen callbacks ────────────────────────────────────
            MappingsScreen.callbacks = new MappingsScreen.Callbacks() {
                @Override
                public void requestFiles() {
                    sendToServer(
                        new RequestMappingFilesPayload()
                    );
                }

                @Override
                public void requestFileContent(String fileName) {
                    sendToServer(
                        new RequestMappingFileContentPayload(fileName)
                    );
                }

                @Override
                public void saveFile(String fileName, String jsonContent) {
                    sendToServer(
                        new SaveMappingFilePayload(fileName, jsonContent)
                    );
                }

                @Override
                public void deleteFile(String fileName) {
                    sendToServer(
                        new DeleteMappingFilePayload(fileName)
                    );
                }

                @Override
                public void requestAttributesList() {
                    sendToServer(
                        new RequestAttributesListPayload()
                    );
                }

                @Override
                public void convertLegacyMappings() {
                    sendToServer(
                        new ConvertLegacyMappingsPayload()
                    );
                }
            };

            // ── OpenGuiPayload → open the mappings screen ──────────────
            AttributificationPayloadHandler.onOpenGui = payload -> {
                MappingsScreen.deliverOpen();
            };

            // ── MappingFilesListPayload → deliver to screen ────────────
            AttributificationPayloadHandler.onMappingFilesList = payload -> {
                MappingsScreen.deliverFilesList(payload.files());
            };

            // ── MappingFileContentPayload → deliver to screen ──────────
            AttributificationPayloadHandler.onMappingFileContent = payload -> {
                MappingsScreen.deliverFileContent(
                    payload.fileName(),
                    payload.jsonContent()
                );
            };

            // ── AttributesListPayload → cache for the search popup ─────
            AttributificationPayloadHandler.onAttributesList = payload -> {
                MappingsScreen.deliverAttributes(payload.attributes());
            };

            // ── LegacyMappingsFoundPayload → deliver to screen ─────────
            AttributificationPayloadHandler.onLegacyMappingsFound = payload -> {
                MappingsScreen.deliverLegacyCount(payload.count());
            };

            // ── MappingOpResultPayload → the result of a request ───────
            AttributificationPayloadHandler.onMappingOpResult = payload -> {
                MappingsScreen.deliverOpResult(
                    payload.op(),
                    payload.fileId(),
                    payload.ok(),
                    payload.messageKey()
                );
            };
        });
    }
}
*///?}
