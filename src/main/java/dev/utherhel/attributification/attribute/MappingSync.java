package dev.utherhel.attributification.attribute;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Sends the server's compiled mappings to the clients and applies them there.
 * <p>
 * Mappings are data-pack files, so only the server reads them. A client also computes attribute
 * values (its own player's, for the HUD and the inventory) and draws item tooltips; without the
 * server's mappings it showed the unmapped numbers. The platform code sends {@link #payload()} to a
 * player who joins, sets {@link #broadcaster} to reach every player after a reload, hands what a
 * client receives to {@link #apply} and calls {@link #resetClient} when the
 * client leaves the server.
 */
public final class MappingSync {

    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type LIST = new TypeToken<List<CompiledMapping>>() {}.getType();

    /** How many rejected mappings are named in the log; the rest are only counted. */
    private static final int MAX_REJECT_LINES = 5;

    /** Sends a payload to every player of the running server; set by the platform code. */
    public static volatile Consumer<SyncMappingsPayload> broadcaster = payload -> {};

    private MappingSync() {}

    /** The mappings in use, for a player who joins; token and mappings come from the same load. */
    public static SyncMappingsPayload payload() {
        MappingLoader.Snapshot current = MappingLoader.snapshot();
        return new SyncMappingsPayload(current.token(), GSON.toJson(current.mappings(), LIST));
    }

    /** Called by {@link MappingLoader} on the server after a load that changed the mappings. */
    static void broadcast(SyncMappingsPayload payload) {
        try {
            broadcaster.accept(payload);
        } catch (RuntimeException e) {
            AttributificationLogger.warn("Could not send the attribute mappings to the players (" + AttributificationLogger.reason(e) + "): their tooltips and" +
                " attribute values may be wrong until they rejoin");
        }
    }

    /**
     * Client side: use the server's mappings. Each one is checked as strictly as a datapack file
     * (valid IDs, finite numbers, equivalence not 0, a known mode and operation conversion); the
     * ones that fail are left out with a warning.
     */
    public static void apply(SyncMappingsPayload payload) {
        if (payload == null) return;
        String token = payload.token() == null ? "" : payload.token();
        if (!token.isEmpty() && token.equals(MappingLoader.token())) {
            return; // the server runs in this game and its mappings are already in use
        }
        List<CompiledMapping> received;
        try {
            received = GSON.fromJson(payload.jsonContent(), LIST);
        } catch (RuntimeException | StackOverflowError e) {
            AttributificationLogger.warn("Could not read the attribute mappings the server sent (" + AttributificationLogger.reason(e) + "): tooltips and" +
                " values on this client may differ from the server. Use the same mod version as the server");
            return;
        }

        List<CompiledMapping> accepted = new ArrayList<>();
        int rejected = 0;
        if (received != null) {
            for (CompiledMapping mapping : received) {
                String reason = mapping == null ? "an empty entry" : mapping.problem();
                if (reason == null) {
                    accepted.add(mapping);
                    continue;
                }
                if (rejected++ < MAX_REJECT_LINES) {
                    AttributificationLogger.warn(
                        "Ignoring an invalid mapping the server sent" +
                            (mapping == null ? "" : " ('" + mapping.primarySource() + "')") + ": " + reason
                    );
                }
            }
        }
        if (rejected > MAX_REJECT_LINES) {
            AttributificationLogger.warn(
                "... and " + (rejected - MAX_REJECT_LINES) + " more invalid mapping(s) from the server ignored"
            );
        }

        MappingLoader.useSynced(accepted);
        AttributificationLogger.info(
            "Using the server's " + accepted.size() + " attribute mappings" +
                (rejected > 0 ? " (" + rejected + " invalid one(s) ignored)" : "")
        );
    }

    /**
     * Client side: the connection ended; drops whatever mappings are in use, whether a remote server
     * sent them or this game's integrated (single player) server loaded them, so nothing of that
     * world carries over to the next one. Safe to call when nothing is loaded.
     */
    public static void resetClient() {
        if (MappingLoader.reset(false)) {
            AttributificationLogger.info("Left the world: its attribute mappings were dropped");
        }
    }
}
