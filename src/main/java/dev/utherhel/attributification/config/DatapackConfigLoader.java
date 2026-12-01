package dev.utherhel.attributification.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.utherhel.attributification.AttributificationLogger;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Loads optional base config from datapack resources at
 * {@code data/<namespace>/attributification/config.json}, in any namespace.
 * <p>
 * This provides a data-driven way to override platform config settings
 * on a per-world/server basis. Currently supports:
 * <ul>
 *   <li>{@code logLevel} - override the debug log level</li>
 * </ul>
 * <p>
 * If several datapacks define a config, the one from the datapack with the highest priority
 * (the last one in the enabled datapack list) is used; a file that cannot be read falls back to
 * the next one. Within one datapack, namespaces are tried in alphabetical order.
 */
public final class DatapackConfigLoader {

    private static final String FILE_PATH = "attributification/config.json";

    // Loaded override values (null = no override)
    private static volatile LogLevel logLevelOverride = null;

    private DatapackConfigLoader() {}

    /**
     * Loads the base config from all datapacks.
     * Called during datapack reload ({@code /reload}).
     *
     * @param resourceManager the current resource manager
     */
    public static void load(ResourceManager resourceManager) {
        // Reset overrides
        logLevelOverride = null;

        List<Candidate> candidates = findConfigs(resourceManager);
        if (candidates.isEmpty()) {
            AttributificationLogger.info(
                "No data pack config found: using the log level from the mod config file"
            );
            return;
        }

        for (Candidate candidate : candidates) {
            if (read(candidate)) {
                // Only the highest-priority readable config file is used
                return;
            }
        }
    }

    /** Every config.json of every pack, highest pack priority first. */
    private static List<Candidate> findConfigs(ResourceManager resourceManager) {
        Map<ResourceLocation, List<Resource>> stacks = resourceManager.listResourceStacks(
            "attributification",
            id -> id.getPath().equals(FILE_PATH)
        );
        if (stacks.isEmpty()) return List.of();

        // Pack order: listPacks() goes from the lowest to the highest priority
        Map<String, Integer> packOrder = new HashMap<>();
        List<PackResources> packs = resourceManager.listPacks().toList();
        for (int i = 0; i < packs.size(); i++) {
            packOrder.put(packs.get(i).packId(), i);
        }

        List<Candidate> candidates = new ArrayList<>();
        List<ResourceLocation> ids = new ArrayList<>(stacks.keySet());
        ids.sort(ResourceLocation::compareTo);
        for (ResourceLocation id : ids) {
            List<Resource> stack = stacks.get(id);
            // A stack is ordered from the lowest to the highest priority as well
            for (int i = 0; i < stack.size(); i++) {
                Resource resource = stack.get(i);
                int priority = packOrder.getOrDefault(resource.sourcePackId(), i);
                candidates.add(new Candidate(id, resource, priority));
            }
        }
        // stable sort: equal priorities keep the alphabetical namespace order
        candidates.sort(Comparator.comparingInt(Candidate::priority).reversed());
        return candidates;
    }

    /** Reads one config file; false if it could not be read, so the next one is tried. */
    private static boolean read(Candidate candidate) {
        String where = candidate.id() + " (data pack " + candidate.resource().sourcePackId() + ")";
        try (
            Reader reader = new InputStreamReader(
                candidate.resource().open(),
                StandardCharsets.UTF_8
            )
        ) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (parsed == null || !parsed.isJsonObject()) {
                AttributificationLogger.warn(
                    "Skipping data pack config " + where + ": it is not a JSON object. Write it as {\"logLevel\": \"WARNINGS\"}"
                );
                return false;
            }
            JsonObject root = parsed.getAsJsonObject();

            if (root.has("logLevel")) {
                String levelStr = root.get("logLevel").getAsString();
                try {
                    LogLevel level = LogLevel.valueOf(
                        levelStr.trim().toUpperCase(Locale.ROOT)
                    );
                    logLevelOverride = level;
                    AttributificationLogger.info(
                        "Loaded logLevel '" + level + "' from data pack config: " + where
                    );
                } catch (IllegalArgumentException e) {
                    AttributificationLogger.warn(
                        "Unknown logLevel '" + levelStr + "' in " + where +
                            ": use NONE, ERRORS, WARNINGS or ALL. The log level from the mod config is used"
                    );
                }
            }
            return true;
        } catch (Exception e) {
            AttributificationLogger.warn(
                "Skipping data pack config " + where + ": it could not be read (" + e + "). Fix it and run /reload"
            );
            return false;
        }
    }

    /**
     * Returns the log level override from datapacks, or {@code null} if
     * no override is present (meaning the platform config should be used).
     */
    public static LogLevel getLogLevelOverride() {
        return logLevelOverride;
    }

    /**
     * Checks if a datapack config override is active.
     */
    public static boolean hasOverride() {
        return logLevelOverride != null;
    }

    private record Candidate(ResourceLocation id, Resource resource, int priority) {}
}
