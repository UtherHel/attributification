package dev.utherhel.attributification.fabric.client.gui;

//? if fabric && >=1.20.5 {
import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.utherhel.attributification.client.gui.MappingsScreen;
import dev.utherhel.attributification.gui.network.*;
import dev.utherhel.attributification.attribute.MappingSync;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.Minecraft;

@Entrypoint(Entrypoint.CLIENT)
public final class AttributificationFabricClientGuiSetup
    implements ClientModInitializer
{

    @Override
    public void onInitializeClient() {
        // Set the callbacks for the common MappingsScreen
        MappingsScreen.callbacks = new MappingsScreen.Callbacks() {
            @Override
            public void requestFiles() {
                ClientPlayNetworking.send(new RequestMappingFilesPayload());
            }

            @Override
            public void requestFileContent(String fileName) {
                ClientPlayNetworking.send(
                    new RequestMappingFileContentPayload(fileName)
                );
            }

            @Override
            public void saveFile(String fileName, String jsonContent) {
                ClientPlayNetworking.send(
                    new SaveMappingFilePayload(fileName, jsonContent)
                );
            }

            @Override
            public void deleteFile(String fileName) {
                ClientPlayNetworking.send(
                    new DeleteMappingFilePayload(fileName)
                );
            }

            @Override
            public void requestAttributesList() {
                ClientPlayNetworking.send(new RequestAttributesListPayload());
            }

            @Override
            public void convertLegacyMappings() {
                ClientPlayNetworking.send(new ConvertLegacyMappingsPayload());
            }
        };

        // When server tells us to open the GUI
        ClientPlayNetworking.registerGlobalReceiver(
            OpenGuiPayload.ID,
            (payload, context) -> {
                context.client().execute(MappingsScreen::deliverOpen);
            }
        );

        // When the server sends the file list
        ClientPlayNetworking.registerGlobalReceiver(
            MappingFilesListPayload.ID,
            (payload, context) -> {
                context.client().execute(() -> {
                    MappingsScreen.deliverFilesList(payload.files());
                });
            }
        );

        // When the server sends file content
        ClientPlayNetworking.registerGlobalReceiver(
            MappingFileContentPayload.ID,
            (payload, context) -> {
                context.client().execute(() -> {
                    MappingsScreen.deliverFileContent(
                        payload.fileName(),
                        payload.jsonContent()
                    );
                });
            }
        );

        // When the server sends attributes list
        ClientPlayNetworking.registerGlobalReceiver(
            AttributesListPayload.ID,
            (payload, context) -> {
                context.client().execute(() -> {
                    MappingsScreen.deliverAttributes(payload.attributes());
                });
            }
        );

        // When the server notifies about legacy mappings
        ClientPlayNetworking.registerGlobalReceiver(
            LegacyMappingsFoundPayload.ID,
            (payload, context) -> {
                context.client().execute(() -> {
                    MappingsScreen.deliverLegacyCount(payload.count());
                });
            }
        );
        // The outcome of a save, delete, convert or read, so the editor reports what really happened
        ClientPlayNetworking.registerGlobalReceiver(
            MappingOpResultPayload.ID,
            (payload, context) -> context.client().execute(() -> MappingsScreen.deliverOpResult(
                payload.op(), payload.fileId(), payload.ok(), payload.messageKey()
            ))
        );
        // The server's mappings: client-side values and tooltips use them; they go when leaving the server
        ClientPlayNetworking.registerGlobalReceiver(
            SyncMappingsPayload.ID,
            (payload, context) -> context.client().execute(() -> MappingSync.apply(payload))
        );
        // In single player the integrated server shares the loaded mappings and still runs (saving) when the
        // client disconnects: they are dropped once it has stopped, a remote server's right away
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (!server.isDedicatedServer()) integratedServerRunning = true;
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (server.isDedicatedServer()) return;
            integratedServerRunning = false;
            Minecraft.getInstance().execute(MappingSync::resetClient);
        });
        ClientPlayConnectionEvents.DISCONNECT.register(
            (handler, client) -> client.execute(() -> {
                if (!integratedServerRunning) MappingSync.resetClient();
                MappingsScreen.resetClientState();
            })
        );
    }

    private static volatile boolean integratedServerRunning;
}
//?}
//? if fabric && <1.20.5 {
/*import dev.kikugie.fletching_table.fabric.Entrypoint;
import dev.utherhel.attributification.client.gui.MappingsScreen;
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
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import dev.utherhel.attributification.attribute.MappingSync;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;

@Environment(EnvType.CLIENT)
@Entrypoint(Entrypoint.CLIENT)
public final class AttributificationFabricClientGuiSetup implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        MappingsScreen.callbacks = new MappingsScreen.Callbacks() {
            @Override
            public void requestFiles() {
                sendToServer(new RequestMappingFilesPayload());
            }

            @Override
            public void requestFileContent(String fileName) {
                sendToServer(new RequestMappingFileContentPayload(fileName));
            }

            @Override
            public void saveFile(String fileName, String jsonContent) {
                sendToServer(new SaveMappingFilePayload(fileName, jsonContent));
            }

            @Override
            public void deleteFile(String fileName) {
                sendToServer(new DeleteMappingFilePayload(fileName));
            }

            @Override
            public void requestAttributesList() {
                sendToServer(new RequestAttributesListPayload());
            }

            @Override
            public void convertLegacyMappings() {
                sendToServer(new ConvertLegacyMappingsPayload());
            }
        };

        ClientPlayNetworking.registerGlobalReceiver(OpenGuiPayload.ID, (client, handler, buf, responseSender) -> {
            client.execute(MappingsScreen::deliverOpen);
        });

        ClientPlayNetworking.registerGlobalReceiver(MappingFilesListPayload.ID, (client, handler, buf, responseSender) -> {
            MappingFilesListPayload payload = MappingFilesListPayload.decode(buf);
            client.execute(() -> MappingsScreen.deliverFilesList(payload.files()));
        });

        ClientPlayNetworking.registerGlobalReceiver(MappingFileContentPayload.ID, (client, handler, buf, responseSender) -> {
            MappingFileContentPayload payload = MappingFileContentPayload.decode(buf);
            client.execute(() -> MappingsScreen.deliverFileContent(payload.fileName(), payload.jsonContent()));
        });

        ClientPlayNetworking.registerGlobalReceiver(AttributesListPayload.ID, (client, handler, buf, responseSender) -> {
            AttributesListPayload payload = AttributesListPayload.decode(buf);
            client.execute(() -> MappingsScreen.deliverAttributes(payload.attributes()));
        });

        ClientPlayNetworking.registerGlobalReceiver(LegacyMappingsFoundPayload.ID, (client, handler, buf, responseSender) -> {
            LegacyMappingsFoundPayload payload = LegacyMappingsFoundPayload.decode(buf);
            client.execute(() -> MappingsScreen.deliverLegacyCount(payload.count()));
        });

        // The outcome of a save, delete, convert or read, so the editor reports what really happened
        ClientPlayNetworking.registerGlobalReceiver(MappingOpResultPayload.ID, (client, handler, buf, responseSender) -> {
            MappingOpResultPayload payload = MappingOpResultPayload.decode(buf);
            client.execute(() -> MappingsScreen.deliverOpResult(payload.op(), payload.fileId(), payload.ok(), payload.messageKey()));
        });

        // The server's mappings: client-side values and tooltips use them; they go when leaving the server
        ClientPlayNetworking.registerGlobalReceiver(SyncMappingsPayload.ID, (client, handler, buf, responseSender) -> {
            SyncMappingsPayload payload = SyncMappingsPayload.decode(buf);
            client.execute(() -> MappingSync.apply(payload));
        });
        // In single player the integrated server shares the loaded mappings and still runs (saving) when the
        // client disconnects: they are dropped once it has stopped, a remote server's right away
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            if (!server.isDedicatedServer()) integratedServerRunning = true;
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (server.isDedicatedServer()) return;
            integratedServerRunning = false;
            Minecraft.getInstance().execute(MappingSync::resetClient);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            if (!integratedServerRunning) MappingSync.resetClient();
            MappingsScreen.resetClientState();
        }));
    }

    private static volatile boolean integratedServerRunning;

    private static void sendToServer(Object payload) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        java.util.function.Consumer<FriendlyByteBuf> encoder;
        java.util.function.Supplier<net.minecraft.resources.ResourceLocation> idSupplier;

        if (payload instanceof RequestMappingFilesPayload p) {
            encoder = p::encode;
            idSupplier = () -> RequestMappingFilesPayload.ID;
        } else if (payload instanceof RequestMappingFileContentPayload p) {
            encoder = p::encode;
            idSupplier = () -> RequestMappingFileContentPayload.ID;
        } else if (payload instanceof SaveMappingFilePayload p) {
            encoder = p::encode;
            idSupplier = () -> SaveMappingFilePayload.ID;
        } else if (payload instanceof DeleteMappingFilePayload p) {
            encoder = p::encode;
            idSupplier = () -> DeleteMappingFilePayload.ID;
        } else if (payload instanceof RequestAttributesListPayload p) {
            encoder = p::encode;
            idSupplier = () -> RequestAttributesListPayload.ID;
        } else if (payload instanceof ConvertLegacyMappingsPayload p) {
            encoder = p::encode;
            idSupplier = () -> ConvertLegacyMappingsPayload.ID;
        } else {
            return;
        }

        encoder.accept(buf);
        ClientPlayNetworking.send(idSupplier.get(), buf);
    }
}
*///?}
