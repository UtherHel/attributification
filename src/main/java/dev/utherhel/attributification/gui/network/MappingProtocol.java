package dev.utherhel.attributification.gui.network;

/**
 * Version of the editor and sync packets.
 * <p>
 * The version is part of every channel id ({@code attributification:save_mapping_file_v3}), so a client
 * and a server with different packet formats do not share the channels: the server sees that the client
 * cannot receive them ({@code canSend} is false), sends neither the editor nor the mappings sync and
 * tells the player why, instead of sending packets the other side would misread. Raise it whenever a
 * packet's format changes.
 */
public final class MappingProtocol {

    // 3: Save carries deflated JSON, the server reports every request (MappingOpResultPayload) and syncs its mappings.
    // Forge and NeoForge use the same number as their channel version.
    public static final int VERSION = 3;

    /** Longest file id or attribute id a packet may hold; longer ones are refused while decoding. */
    public static final int MAX_ID_LENGTH = 256;
    /** Longest list (attributes, files) a packet may announce. */
    public static final int MAX_LIST_SIZE = 10000;

    private MappingProtocol() {
    }

    /** The channel path of a packet name in this version. */
    public static String path(String name) {
        return name + "_v" + VERSION;
    }

    /**
     * A list size read from a packet, checked before anything is allocated: at most {@link #MAX_LIST_SIZE}
     * and at most one element per remaining byte.
     */
    public static int checkedListSize(int size, int readableBytes) {
        if (size < 0 || size > MAX_LIST_SIZE || size > readableBytes) {
            throw new IllegalArgumentException("bad list size " + size + " in a mapping packet");
        }
        return size;
    }
}
