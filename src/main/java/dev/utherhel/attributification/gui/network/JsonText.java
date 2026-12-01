package dev.utherhel.attributification.gui.network;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import net.minecraft.network.FriendlyByteBuf;

/**
 * The JSON of a mapping file inside a packet, deflate-compressed.
 * <p>
 * A plain string is limited to 32767 characters, and a packet from the client to the server to
 * 32767 bytes in all, so a large mapping file could neither be opened nor saved (the client was
 * disconnected). Compressed, a file of a few hundred kilobytes fits.
 * <p>
 * A packet from the client keeps the compressed bytes ({@link #readCompressedToServer}); the server
 * inflates them with {@link #inflate} only after checking the sender's permission, so a client without
 * permission cannot make the network thread inflate anything.
 */
public final class JsonText {

    /** What a client-to-server packet may hold, less room for the file name and the packet's own bytes. */
    public static final int MAX_COMPRESSED_TO_SERVER = 30000;
    /** Largest mapping file a client may send, inflated. */
    public static final int MAX_INFLATED_TO_SERVER = 1024 * 1024;
    /** Never inflate more than this from the server: a malformed packet cannot make the client run out of memory. */
    private static final int MAX_INFLATED = 8 * 1024 * 1024;
    private static final int MAX_COMPRESSED = 2 * 1024 * 1024;

    /** The data inflates to more than the allowed size. */
    public static final class TooLargeException extends IllegalArgumentException {
        TooLargeException(int limit) {
            super("mapping file larger than " + limit + " bytes");
        }
    }

    private JsonText() {
    }

    public static byte[] compress(String json) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            deflater.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return out.toByteArray();
    }

    /** Whether {@code json} fits into a packet to the server and is not larger than the server accepts. */
    public static boolean fitsToServer(String json) {
        return json.length() <= MAX_INFLATED_TO_SERVER
            && json.getBytes(StandardCharsets.UTF_8).length <= MAX_INFLATED_TO_SERVER
            && compress(json).length <= MAX_COMPRESSED_TO_SERVER;
    }

    public static void write(FriendlyByteBuf buf, String json) {
        buf.writeByteArray(compress(json));
    }

    /** Server to client: reads and inflates at once, up to 8 MB. */
    public static String read(FriendlyByteBuf buf) {
        return inflate(buf.readByteArray(MAX_COMPRESSED), MAX_INFLATED);
    }

    /** Client to server: only the compressed bytes, at most {@link #MAX_COMPRESSED_TO_SERVER}. */
    public static byte[] readCompressedToServer(FriendlyByteBuf buf) {
        return buf.readByteArray(MAX_COMPRESSED_TO_SERVER);
    }

    /**
     * Inflates at most {@code limit} bytes.
     *
     * @throws TooLargeException        when the data inflates to more than {@code limit} bytes
     * @throws IllegalArgumentException when the data is not valid deflate data
     */
    public static String inflate(byte[] compressed, int limit) {
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int total = 0;
            for (int n; (n = in.read(chunk)) > 0; ) {
                total += n;
                if (total > limit) {
                    throw new TooLargeException(limit);
                }
                out.write(chunk, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalArgumentException("broken mapping file data: " + e.getMessage(), e);
        }
    }
}
