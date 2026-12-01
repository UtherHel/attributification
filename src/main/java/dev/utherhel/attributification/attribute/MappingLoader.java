package dev.utherhel.attributification.attribute;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.DatapackConfigLoader;
import dev.utherhel.attributification.gui.network.SyncMappingsPayload;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Loads attribute mappings from datapack JSON files.
 * <p>
 * Files are loaded from {@code data/<namespace>/attributification/mappings/*.json}
 * on every resource reload (server start, /reload).
 * <p>
 * The mod ships its own built-in datapack at
 * {@code data/attributification/attributification/mappings/defaults.json},
 * which users can override or disable like any other datapack.
 * <p>
 * Threads: {@link #load} runs on the reload thread and on the server thread (the editor), and in
 * single player the client thread reads (and, through {@link MappingSync}, replaces) the same
 * state. Everything in use is one immutable {@link Snapshot} behind a volatile field, replaced as a
 * whole; the writers are serialized by a lock.
 */
public final class MappingLoader {

    private static final Gson GSON = new GsonBuilder().setLenient().create();
    private static final String DIRECTORY = "attributification/mappings";

    /** Larger files are skipped instead of being read into memory; no real mapping file comes near this. */
    static final int MAX_FILE_BYTES = 8 * 1024 * 1024;

    /**
     * The mappings in use.
     *
     * @param mappings   the compiled mappings (immutable)
     * @param token      identifies the load in this game that produced them, so a client can tell its own
     *                   integrated server's mappings apart; empty for mappings that did not come from a load here
     * @param fromServer whether they came from a remote server (and must go when leaving it)
     */
    record Snapshot(List<CompiledMapping> mappings, String token, boolean fromServer) {
        static final Snapshot EMPTY = new Snapshot(List.of(), "", false);
    }

    private static volatile Snapshot snapshot = Snapshot.EMPTY;
    private static final Object LOCK = new Object();

    /** The fields a mapping can have; anything else is most likely a typo and is reported. */
    private static final Set<String> FIELDS = Set.of(
        "source", "sources", "target", "targets", "exclude", "mode", "equivalence",
        "conversionEquivalence", "subtractValue", "operationConversion", "comment", "_comment"
    );

    private MappingLoader() {}

    /**
     * Returns the currently loaded mappings, or an empty list if none loaded.
     */
    public static List<CompiledMapping> getMappings() {
        return snapshot.mappings();
    }

    static Snapshot snapshot() {
        return snapshot;
    }

    static String token() {
        return snapshot.token();
    }

    /** Client side: replaces the mappings with the ones the server sent (already validated, see {@link MappingSync}). */
    static void useSynced(List<CompiledMapping> mappings) {
        synchronized (LOCK) {
            snapshot = new Snapshot(List.copyOf(mappings), "", true);
            Attributifaction.reloadAttributeUnifier();
        }
    }

    /**
     * Client side: drops the mappings in use; with {@code onlyFromServer} only when they came from a
     * remote server. Returns whether anything was dropped.
     */
    static boolean reset(boolean onlyFromServer) {
        synchronized (LOCK) {
            Snapshot current = snapshot;
            if (onlyFromServer && !current.fromServer()) return false;
            snapshot = Snapshot.EMPTY;
            Attributifaction.reloadAttributeUnifier();
            return !current.mappings().isEmpty() || current.fromServer() || !current.token().isEmpty();
        }
    }

    /**
     * Reloads all mappings from datapack JSON files.
     * Called on server start and /reload.
     */
    public static void load(ResourceManager resourceManager) {
        SyncMappingsPayload payload;
        synchronized (LOCK) {
            payload = loadLocked(resourceManager);
        }
        // Sent outside the lock: a client thread applying a sync in single player must not wait for the network.
        if (payload != null) MappingSync.broadcast(payload);
    }

    /** @return what to send to the players, or null when nothing changed */
    private static SyncMappingsPayload loadLocked(ResourceManager resourceManager) {
        // Also load datapack config first
        DatapackConfigLoader.load(resourceManager);

        Map<ResourceLocation, Resource> resources = resourceManager.listResources(
            DIRECTORY,
            id -> id.getPath().endsWith(".json")
        );

        List<CompiledMapping> result = new ArrayList<>();
        int problems = 0;
        AttributificationLogger.resetWarnOnce();

        // Sorted so that when two datapacks define the same source, which one
        // wins is deterministic instead of depending on map iteration order.
        List<ResourceLocation> fileIds = new ArrayList<>(resources.keySet());
        fileIds.sort(ResourceLocation::compareTo);

        for (ResourceLocation fileId : fileIds) {
            int[] fileProblems = {0};
            List<CompiledMapping> fromFile = readFile(fileId, resources.get(fileId), fileProblems);
            result.addAll(fromFile);
            problems += fileProblems[0];
        }

        List<CompiledMapping> compiled;
        List<String> knownIds = List.of();
        if (result.isEmpty()) {
            AttributificationLogger.info(
                "No attribute mappings found in the data packs (data/<namespace>/attributification/mappings/*.json): no attributes are converted"
            );
            compiled = List.of();
        } else {
            // Expand wildcards, drop cycles and collapse alias chains before the
            // runtime ever sees a mapping.
            knownIds = registeredAttributeIds();
            int[] compileProblems = {0};
            compiled = MappingCompiler.compile(
                result,
                knownIds,
                message -> {
                    compileProblems[0]++;
                    AttributificationLogger.warn(message);
                },
                AttributificationLogger::info
            );
            problems += compileProblems[0];
            summarize(result.size(), compiled, knownIds, problems);
        }

        Snapshot current = snapshot;
        if (!current.fromServer() && !current.token().isEmpty() && current.mappings().equals(compiled)) {
            // Same result as the load in use: the runtime and the players already have it.
            AttributificationLogger.info("The attribute mappings did not change");
            return null;
        }

        snapshot = new Snapshot(List.copyOf(compiled), UUID.randomUUID().toString(), false);

        // Notify the system to rebuild caches
        Attributifaction.reloadAttributeUnifier();
        return MappingSync.payload();
    }

    /** The mappings of one file; whatever is wrong with the file is logged and counted, never thrown. */
    private static List<CompiledMapping> readFile(ResourceLocation fileId, Resource resource, int[] problems) {
        List<CompiledMapping> out = new ArrayList<>();
        try {
            String text = readText(fileId, resource);
            if (text == null) {
                problems[0]++;
                return out;
            }
            JsonElement parsed = GSON.fromJson(text, JsonElement.class);
            if (parsed == null || !parsed.isJsonObject()) {
                AttributificationLogger.warn("Skipping file " + fileId + ": it is not a JSON object. Write it as {\"mappings\": [ ... ]}");
                problems[0]++;
                return out;
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonElement list = root.get("mappings");
            if (list == null || !list.isJsonArray()) {
                AttributificationLogger.warn("Skipping file " + fileId + ": it has no \"mappings\" list. Put the mappings in {\"mappings\": [ ... ]}");
                problems[0]++;
                return out;
            }

            int index = 0;
            for (JsonElement elem : list.getAsJsonArray()) {
                index++;
                String where = "mapping #" + index + " in " + fileId;
                if (elem == null || !elem.isJsonObject()) {
                    AttributificationLogger.warn("Skipping " + where + ": it is not a JSON object. Write it as {\"source\": \"...\", \"target\": \"...\"}");
                    problems[0]++;
                    continue;
                }
                CompiledMapping mapping = parseMapping(elem.getAsJsonObject(), where);
                if (mapping != null) {
                    out.add(mapping);
                } else {
                    problems[0]++;
                }
            }
        } catch (Exception | StackOverflowError e) {
            // StackOverflowError: absurdly deep nesting; the parser recurses per level.
            AttributificationLogger.warn(
                "Skipping file " + fileId + ": it could not be read as JSON (" + describe(e) + "). Fix it and run /reload"
            );
            problems[0]++;
        }
        return out;
    }

    /** The file as text, or null (logged) when it is too large to be a mapping file. */
    private static String readText(ResourceLocation fileId, Resource resource) throws IOException {
        byte[] bytes;
        try (InputStream in = resource.open()) {
            bytes = in.readNBytes(MAX_FILE_BYTES + 1);
        }
        if (bytes.length > MAX_FILE_BYTES) {
            AttributificationLogger.warn(
                "Skipping file " + fileId + ": it is larger than " + (MAX_FILE_BYTES / (1024 * 1024)) + " MB. Split it into smaller files"
            );
            return null;
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        // Editors on Windows like to start UTF-8 files with a byte order mark, which the parser rejects.
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    private static String describe(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) return e.getClass().getSimpleName();
        // A parser message carries the JSON path, which for a deeply nested file is enormous.
        return message.length() > 200 ? message.substring(0, 197) + "..." : message;
    }

    /**
     * One line: how many mappings work, wait for a mod that is not installed, or name an unknown attribute.
     * "Waiting" follows the rule of {@link MappingCompiler}: an unregistered ID whose mod is installed is a typo.
     */
    private static void summarize(int entries, List<CompiledMapping> compiled, List<String> knownIds, int problems) {
        Set<String> known = new HashSet<>(knownIds);
        Set<String> namespaces = MappingCompiler.namespaces(knownIds);
        int active = 0;
        int waiting = 0;
        for (CompiledMapping mapping : compiled) {
            String source = mapping.primarySource();
            boolean sourceKnown = known.contains(source);
            boolean anyTarget = false;
            boolean targetTypo = false;
            for (String target : mapping.targets()) {
                if (known.contains(target)) anyTarget = true;
                else if (namespaces.contains(MappingCompiler.namespaceOf(target))) targetTypo = true;
            }
            if (sourceKnown && anyTarget) {
                active++;
            } else if (sourceKnown ? !targetTypo : !namespaces.contains(MappingCompiler.namespaceOf(source))) {
                waiting++;
            }
        }
        int unknown = compiled.size() - active - waiting;
        AttributificationLogger.summary(
            entries + " attribute mapping entries (" + compiled.size() + " mappings after wildcards): " + active +
                " active, " + waiting + " waiting for mods that are not installed" +
                (unknown > 0 ? ", " + unknown + " with an unknown attribute ID" : "") +
                (problems > 0 ? ", " + problems + " problem(s) (see the warnings above)" : "") + "."
        );
    }

    /**
     * Every registered attribute ID, used to expand wildcard sources.
     * <p>
     * Empty if the registry is not populated yet, in which case wildcard
     * patterns simply match nothing and concrete mappings are unaffected.
     */
    private static List<String> registeredAttributeIds() {
        List<String> ids = new ArrayList<>();
        try {
            for (ResourceLocation id : BuiltInRegistries.ATTRIBUTE.keySet()) {
                ids.add(id.toString());
            }
        } catch (Exception e) {
            AttributificationLogger.warn(
                "Could not read the list of registered attributes (" + describe(e) + "): mappings with a" +
                    " wildcard (*) source match nothing until the next /reload"
            );
        }
        return ids;
    }

    /**
     * Parses a single mapping JSON object into a CompiledMapping; null (with a warning saying why)
     * when it cannot be used.
     */
    private static CompiledMapping parseMapping(
        JsonObject obj,
        String fileId
    ) {
        try {
            for (String key : obj.keySet()) {
                if (!FIELDS.contains(key)) {
                    AttributificationLogger.warn(
                        "Ignoring unknown field '" + key + "' in " + fileId + suggest(key, FIELDS)
                    );
                }
            }

            // ── Sources ──────────────────────────────────────────────────
            // "source" and "sources" each take a string or a list of strings.
            List<String> sources = new ArrayList<>();
            readIds(obj, "sources", false, sources, fileId);
            readIds(obj, "source", false, sources, fileId);
            if (sources.isEmpty()) {
                AttributificationLogger.warn(
                    "Skipping " + fileId + ": it has no source. Add \"source\": \"mod_id:name\" (or \"sources\": [...])"
                );
                return null;
            }

            // ── Targets ──────────────────────────────────────────────────
            // "target" may also be one comma-separated string of fallback targets.
            List<String> targets = new ArrayList<>();
            readIds(obj, "targets", false, targets, fileId);
            readIds(obj, "target", true, targets, fileId);
            if (targets.isEmpty()) {
                AttributificationLogger.warn(
                    "Skipping " + fileId + ": it has no target. Add \"target\": \"mod_id:name\" (or \"targets\": [...])"
                );
                return null;
            }

            // ── Exclusions ───────────────────────────────────────────────
            List<String> exclude = new ArrayList<>();
            readIds(obj, "exclude", false, exclude, fileId);

            String where = fileId + " (" + sources.get(0) + ")";
            Double equivalence = readNumber(obj, "equivalence", 1.0, where);
            Double conversionEquivalence = readNumber(obj, "conversionEquivalence", 0.0, where);
            Double subtractValue = readNumber(obj, "subtractValue", 0.0, where);
            String mode = readText(obj, "mode", "bidirectional", where);
            String operationConversion = readText(obj, "operationConversion", "DEFAULT", where);
            if (
                equivalence == null || conversionEquivalence == null || subtractValue == null ||
                mode == null || operationConversion == null
            ) {
                return null; // the reason is already logged
            }

            CompiledMapping mapping = new CompiledMapping(
                sources,
                targets,
                exclude,
                equivalence,
                conversionEquivalence,
                mode,
                subtractValue,
                operationConversion
            );
            // NaN / Infinity (the lenient parser accepts them), equivalence 0, unknown mode or operation.
            String problem = mapping.valueError();
            if (problem != null) {
                AttributificationLogger.warn("Skipping " + where + ": " + problem);
                return null;
            }
            return mapping;
        } catch (Exception e) {
            AttributificationLogger.warn(
                "Skipping " + fileId + ": it could not be read (" + describe(e) + "). Check its fields and values"
            );
            return null;
        }
    }

    /**
     * Adds the IDs under {@code key} (a string or a list of strings) to {@code out}. Nulls and
     * non-strings are skipped with a warning; with {@code commaSeparated} a string may hold several
     * IDs separated by commas.
     */
    private static void readIds(JsonObject obj, String key, boolean commaSeparated, List<String> out, String where) {
        JsonElement value = obj.get(key);
        if (value == null || value.isJsonNull()) return;
        List<JsonElement> items = new ArrayList<>();
        if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            for (JsonElement item : array) items.add(item);
        } else {
            items.add(value);
        }
        for (JsonElement item : items) {
            if (item == null || item.isJsonNull()) {
                AttributificationLogger.warn("Ignoring null in '" + key + "' of " + where + ": remove it or write an attribute ID");
                continue;
            }
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                AttributificationLogger.warn(
                    "Ignoring " + shorten(item) + " in '" + key + "' of " + where +
                        ": attribute IDs must be strings like \"minecraft:armor\""
                );
                continue;
            }
            String text = item.getAsString();
            if (commaSeparated) {
                for (String part : text.split(",")) {
                    String trimmed = part.trim();
                    if (!trimmed.isEmpty()) out.add(trimmed);
                }
            } else {
                String trimmed = text.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
    }

    /** The number under {@code key}, {@code def} when it is absent, or null (logged) when it is not a number. */
    private static Double readNumber(JsonObject obj, String key, double def, String where) {
        JsonElement e = obj.get(key);
        if (e == null || e.isJsonNull()) return def;
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isNumber()) return p.getAsDouble();
            if (p.isString()) {
                try {
                    return Double.parseDouble(p.getAsString().trim());
                } catch (NumberFormatException ignored) {
                    // reported below
                }
            }
        }
        AttributificationLogger.warn("Skipping " + where + ": '" + key + "' must be a number like 1.5, found " +
            shorten(e));
        return null;
    }

    /** The string under {@code key}, {@code def} when it is absent, or null (logged) when it is not a string. */
    private static String readText(JsonObject obj, String key, String def, String where) {
        JsonElement e = obj.get(key);
        if (e == null || e.isJsonNull()) return def;
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) return e.getAsString();
        AttributificationLogger.warn("Skipping " + where + ": '" + key + "' must be text in quotes, found " +
            shorten(e));
        return null;
    }

    private static String shorten(JsonElement e) {
        String text = String.valueOf(e);
        return text.length() > 60 ? text.substring(0, 57) + "..." : text;
    }

    /** ", did you mean 'x'?" for a field name one or two letters away from a known one. */
    private static String suggest(String key, Set<String> known) {
        String best = null;
        int bestDistance = 3;
        for (String option : known) {
            int d = distance(key.toLowerCase(Locale.ROOT), option.toLowerCase(Locale.ROOT));
            if (d < bestDistance) {
                bestDistance = d;
                best = option;
            }
        }
        return best == null ? ": check the spelling or remove it" : ": did you mean '" + best + "'?";
    }

    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }
}
