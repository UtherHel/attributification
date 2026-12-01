package dev.utherhel.attributification.gui.network;

import dev.utherhel.attributification.AttributificationLogger;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
//? if >=1.21.11 {
/*import net.minecraft.server.permissions.Permissions;
*///?}

/**
 * Server-side permission check for the mapping editor's client-to-server requests.
 * <p>
 * The editor is opened by an operator-only command, but its packets can be sent by any connected
 * client, so every request that reads, writes, deletes or converts mapping files checks the
 * sender again here, with the same level as the command.
 */
public final class AdminGate {

    /** Game master level (2), the level of {@code /gamerule} and similar commands. */
    public static final int PERMISSION_LEVEL = 2;

    /** A refused player is logged at most once in this time; the refusals in between are counted. */
    private static final long LOG_INTERVAL_MS = 60000;
    /** Per player: time of the last warning, refusals not logged since. */
    private static final Map<UUID, long[]> REFUSALS = new ConcurrentHashMap<>();

    private AdminGate() {
    }

    public static boolean isAllowed(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        if (isOperator(player)) {
            return true;
        }
        logRefusal(player);
        return false;
    }

    /** One warning per player per {@link #LOG_INTERVAL_MS}, so a client spamming requests cannot flood the log. */
    private static void logRefusal(ServerPlayer player) {
        long now = System.currentTimeMillis();
        if (REFUSALS.size() > 256) {
            REFUSALS.values().removeIf(entry -> now - entry[0] > LOG_INTERVAL_MS);
        }
        long[] entry = REFUSALS.computeIfAbsent(player.getUUID(), uuid -> new long[] {0, 0});
        long suppressed;
        synchronized (entry) {
            if (entry[0] != 0 && now - entry[0] < LOG_INTERVAL_MS) {
                entry[1]++;
                return;
            }
            suppressed = entry[1];
            entry[0] = now;
            entry[1] = 0;
        }
        AttributificationLogger.warn("Ignoring a mapping editor request from " + player.getName().getString()
            + ": it needs operator permission level " + PERMISSION_LEVEL + " (/op)"
            + (suppressed > 0 ? " (" + suppressed + " more refused since the last warning)" : ""));
    }

    public static boolean isOperator(ServerPlayer player) {
        //? if >=1.21.11 {
        /*return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
        *///?} else {
        return player.hasPermissions(PERMISSION_LEVEL);
        //?}
    }

    /** For {@code .requires(...)} of the editor command. */
    public static boolean isOperator(CommandSourceStack source) {
        //? if >=1.21.11 {
        /*return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
        *///?} else {
        return source.hasPermission(PERMISSION_LEVEL);
        //?}
    }
}
