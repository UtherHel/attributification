package dev.utherhel.attributification.gui.network;

import dev.utherhel.attributification.Attributifaction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
//? if >=1.20.5 {
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//?}

/**
 * Server → Client: the outcome of an editor request, sent for every save, delete, convert and read
 * (also when the request was refused), so the editor shows what really happened.
 *
 * @param op         {@link #OP_SAVE}, {@link #OP_DELETE}, {@link #OP_CONVERT} or {@link #OP_READ}
 * @param fileId     the file the request was about, {@code ""} when unknown or invalid
 * @param ok         whether the request succeeded
 * @param messageKey translation key of the message, one of {@code gui.attributification.mappings.result.*}
 *                   ({@code ""} for a read that succeeded)
 */
//? if >=1.20.5 {
public record MappingOpResultPayload(String op, String fileId, boolean ok, String messageKey) implements CustomPacketPayload {
//?} else {
/*public record MappingOpResultPayload(String op, String fileId, boolean ok, String messageKey) {
*///?}

    public static final String OP_SAVE = "save";
    public static final String OP_DELETE = "delete";
    public static final String OP_CONVERT = "convert";
    public static final String OP_READ = "read";

    //? if >=1.20.5 {
    public static final Type<MappingOpResultPayload> ID = new Type<>(
        //? if >=1.21 {
        ResourceLocation.fromNamespaceAndPath(Attributifaction.MOD_ID, MappingProtocol.path("mapping_op_result"))
        //?} else {
        /*new ResourceLocation(Attributifaction.MOD_ID, MappingProtocol.path("mapping_op_result"))
        *///?}
    );

    public static final StreamCodec<FriendlyByteBuf, MappingOpResultPayload> CODEC =
        StreamCodec.of((buf, payload) -> payload.encode(buf), MappingOpResultPayload::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
    //?} else {
    /*public static final ResourceLocation ID = new ResourceLocation(Attributifaction.MOD_ID, MappingProtocol.path("mapping_op_result"));
    *///?}

    public static MappingOpResultPayload decode(FriendlyByteBuf buf) {
        return new MappingOpResultPayload(
            buf.readUtf(16), buf.readUtf(MappingProtocol.MAX_ID_LENGTH), buf.readBoolean(), buf.readUtf(128)
        );
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeUtf(this.op, 16);
        buf.writeUtf(this.fileId, MappingProtocol.MAX_ID_LENGTH);
        buf.writeBoolean(this.ok);
        buf.writeUtf(this.messageKey, 128);
    }
}
