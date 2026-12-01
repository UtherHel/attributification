package dev.utherhel.attributification.gui.network;

import dev.utherhel.attributification.Attributifaction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
//? if >=1.20.5 {
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//?}

/**
 * Client → Server: sends an edited mapping file to be saved.
 * <p>
 * The JSON stays deflate-compressed in the packet (at most {@link JsonText#MAX_COMPRESSED_TO_SERVER} bytes);
 * the server inflates it, up to {@link JsonText#MAX_INFLATED_TO_SERVER}, only after checking the sender's
 * permission ({@code MappingFileService.saveCompressed}).
 *
 * @param fileName       the file id to save as
 * @param compressedJson the entire JSON content to write, deflated by {@link JsonText#compress}
 */
//? if >=1.20.5 {
public record SaveMappingFilePayload(String fileName, byte[] compressedJson) implements CustomPacketPayload {
//?} else {
/*public record SaveMappingFilePayload(String fileName, byte[] compressedJson) {
*///?}

    //? if >=1.20.5 {
    public static final Type<SaveMappingFilePayload> ID = new Type<>(
        //? if >=1.21 {
        ResourceLocation.fromNamespaceAndPath(Attributifaction.MOD_ID, MappingProtocol.path("save_mapping_file"))
        //?} else {
        /*new ResourceLocation(Attributifaction.MOD_ID, MappingProtocol.path("save_mapping_file"))
        *///?}
    );

    public static final StreamCodec<FriendlyByteBuf, SaveMappingFilePayload> CODEC =
        StreamCodec.of((buf, payload) -> payload.encode(buf), SaveMappingFilePayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
    //?} else {
    /*public static final ResourceLocation ID = new ResourceLocation(Attributifaction.MOD_ID, MappingProtocol.path("save_mapping_file"));
    *///?}

    /** Client side: compresses {@code jsonContent} for the packet. */
    public SaveMappingFilePayload(String fileName, String jsonContent) {
        this(fileName, JsonText.compress(jsonContent));
    }

    public static SaveMappingFilePayload decode(FriendlyByteBuf buf) {
        return new SaveMappingFilePayload(buf.readUtf(MappingProtocol.MAX_ID_LENGTH), JsonText.readCompressedToServer(buf));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(this.fileName);
        buf.writeByteArray(this.compressedJson);
    }
}
