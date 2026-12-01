package dev.utherhel.attributification.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import dev.utherhel.attributification.AttributificationLogger;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Converts the mappings of the legacy Fzzy Config file of Attributification 2.0.x to the datapack JSON format.
 * <p>
 * 2.0.x registered its config as {@code attributification:attributification} with Fzzy Config 0.7.6, which by
 * default writes TOML to {@code config/<namespace>/<path>.toml}: on every loader and Minecraft version that is
 * {@code config/attributification/attributification.toml}. The other names of {@link #LEGACY_FILES} (a JSON5 file
 * or a file in the root config folder) are looked for as well, and every one that is found is converted; a mapping
 * that two files share is taken once.
 * <p>
 * The old format stored mappings under the {@code dynamicMappings} and {@code staticMappings}
 * arrays of the config file (in TOML, {@code [[dynamicMappings]]} tables). Both are converted: a static
 * (registry-level) mapping becomes an ordinary bidirectional mapping, which changes how it works, so such entries get a
 * {@code _comment}. Entries without a source or a target, and elements that are not objects,
 * are skipped one by one with a warning.
 * <p>
 * A {@code .toml} file is read with {@link LegacyTomlReader}; any other file with Gson's lenient parser, which
 * understands the JSON5 that Fzzy Config writes ({@code //} and block comments, unquoted keys, single-quoted strings).
 * <p>
 * Once converted, each old config file is renamed with a {@code .converted} suffix (for example
 * {@code attributification.toml.converted}, or {@code .converted.N} if that name is taken) so the conversion only
 * happens once.
 */
public final class LegacyMappingConverter {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /**
     * Where a legacy config may be, relative to the config directory, the Fzzy Config default first. A file of the
     * current mod never has these names: Fabric uses {@code attributification.json}, Forge and NeoForge
     * {@code attributification-common.toml}.
     */
    private static final List<String> LEGACY_FILES = List.of(
        "attributification/attributification.toml",
        "attributification/attributification.json5",
        "attributification.toml",
        "attributification.json5"
    );
    private static final String CONVERTED_SUFFIX = ".converted";
    private static final String DYNAMIC = "dynamicMappings";
    private static final String STATIC = "staticMappings";

    /** Keys of a legacy entry that are carried over; anything else is reported. */
    private static final Set<String> KNOWN_KEYS = Set.of(
        "sourceAttribute", "targetAttribute", "sources", "targets", "exclude",
        "equivalence", "conversionEquivalence", "unidirectional", "onlyVisualChange",
        "fullReplacement", "subtractValue", "operationConversion", "comment", "_comment"
    );

    private LegacyMappingConverter() {}

    /**
     * Counts the legacy mappings that {@link #convertAndSave(Path, Path)} would convert.
     *
     * @param configDir the platform config directory (e.g. {@code FabricLoader.getInstance().getConfigDir()})
     * @return the number of distinct convertible dynamic and static mappings over all legacy files, or 0 if there is none
     */
    public static int countLegacyMappings(Path configDir) {
        return collect(configDir, false).mappings.size();
    }

    /**
     * Converts the legacy mappings of every legacy file and writes them as a datapack mapping file at the given path.
     * <p>
     * If the output file already exists and is a mapping file, the converted mappings are merged
     * into it, skipping ones with the same sources and targets. If it exists but cannot be read,
     * it is left alone and a free name {@code <name>_2.json}, {@code <name>_3.json}, ... is used.
     * The file is written through a temporary file and an atomic move. Afterwards every legacy file that gave at
     * least one mapping is renamed with a {@code .converted} suffix so the conversion is not repeated; a failed rename
     * is logged and does not change the result. A file that could not be read, or gave no mapping, is left as is.
     *
     * @param configDir  the platform config directory
     * @param outputPath the full path to write the new JSON file (e.g. world datapack dir + filename)
     * @return the number of distinct legacy mappings now present in the output (newly added plus already there),
     *         or 0 if nothing was converted or the output could not be written
     */
    public static int convertAndSave(Path configDir, Path outputPath) {
        List<Path> legacyFiles = findLegacyFiles(configDir);
        if (legacyFiles.isEmpty()) return 0;

        Collected collected = collect(configDir, true);
        List<JsonObject> converted = collected.mappings;
        if (converted.isEmpty()) {
            AttributificationLogger.warn("Nothing converted: no entry in " + legacyFiles + " could be converted (see the warnings above)");
            return 0;
        }

        Path target;
        int added;
        try {
            target = outputPath;
            JsonArray mappings = new JsonArray();
            if (Files.exists(outputPath)) {
                JsonArray existing = readMappingFile(outputPath);
                if (existing != null) {
                    mappings = existing;
                } else {
                    target = freeOutputName(outputPath);
                    AttributificationLogger.warn(
                        outputPath + " already exists and is not a mapping file, so it is left as is: the converted mappings go to " + target.getFileName()
                    );
                }
            }

            Set<String> present = new HashSet<>();
            for (JsonElement e : mappings) {
                if (e != null && e.isJsonObject()) present.add(key(e.getAsJsonObject()));
            }
            added = 0;
            for (JsonObject entry : converted) {
                if (present.add(key(entry))) {
                    mappings.add(entry);
                    added++;
                }
            }

            if (added > 0 || !target.equals(outputPath) || !Files.exists(target)) {
                JsonObject rootOut = new JsonObject();
                rootOut.add("mappings", mappings);
                writeAtomically(target, GSON.toJson(rootOut));
            }
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.error("Could not write the converted legacy mappings to " + outputPath + " (" + e + "): check that the world folder is writable");
            return 0;
        }
        AttributificationLogger.info(
            "Converted " + converted.size() + " legacy mappings from " + collected.files + " to " + target +
                " (" + added + " new, " + (converted.size() - added) + " already there)"
        );

        // Rename the legacy files so the conversion doesn't repeat
        for (Path legacyFile : collected.files) {
            try {
                Path renamed = freeConvertedName(legacyFile);
                Files.move(legacyFile, renamed);
            } catch (IOException | RuntimeException e) {
                AttributificationLogger.warn(
                    "The legacy mappings were converted, but " + legacyFile + " could not be renamed (" + e + "): rename or delete it by hand, or it will be offered for conversion again"
                );
            }
        }
        return converted.size();
    }

    // ── Finding ─────────────────────────────────────────────────────────

    /** The legacy config files that exist in {@code configDir}, in {@link #LEGACY_FILES} order. */
    private static List<Path> findLegacyFiles(Path configDir) {
        List<Path> found = new ArrayList<>();
        if (configDir == null) return found;
        for (String name : LEGACY_FILES) {
            Path file = configDir.resolve(name);
            if (Files.isRegularFile(file)) found.add(file);
        }
        return found;
    }

    /** The distinct converted mappings of all legacy files, and the files that gave at least one of them. */
    private static final class Collected {
        final List<JsonObject> mappings = new ArrayList<>();
        final List<Path> files = new ArrayList<>();
    }

    private static Collected collect(Path configDir, boolean log) {
        Collected collected = new Collected();
        Set<String> seen = new HashSet<>();
        for (Path legacyFile : findLegacyFiles(configDir)) {
            JsonObject root = readLegacy(legacyFile);
            if (root == null) continue;
            List<JsonObject> converted = convertAll(root, legacyFile, log);
            if (converted.isEmpty()) continue;
            collected.files.add(legacyFile);
            int duplicates = 0;
            for (JsonObject entry : converted) {
                if (seen.add(key(entry))) {
                    collected.mappings.add(entry);
                } else {
                    duplicates++;
                }
            }
            if (log && duplicates > 0) {
                AttributificationLogger.info(duplicates + " mappings of " + legacyFile + " are already in another legacy file or twice in it: they are converted once");
            }
        }
        return collected;
    }

    // ── Reading ─────────────────────────────────────────────────────────

    /** Parses a legacy TOML or JSON5 file; {@code null} (with a warning) if it is not a readable object. */
    private static JsonObject readLegacy(Path legacyFile) {
        try {
            String content = Files.readString(legacyFile, StandardCharsets.UTF_8);
            JsonElement parsed = isToml(legacyFile) ? LegacyTomlReader.parse(content) : parseLenient(dropTrailingCommas(content));
            if (parsed == null || !parsed.isJsonObject()) {
                AttributificationLogger.warn("Skipping legacy config " + legacyFile + ": it is not a JSON object, so there is nothing to convert. Fix or remove the file");
                return null;
            }
            return parsed.getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.warn("Could not read legacy config " + legacyFile + " (" + e + "): nothing is converted from it. Fix or remove the file");
            return null;
        }
    }

    private static boolean isToml(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".toml");
    }

    /** The {@code mappings} array of an existing mapping file, or {@code null} if it is not one. */
    private static JsonArray readMappingFile(Path file) {
        try {
            JsonElement parsed = parseLenient(Files.readString(file, StandardCharsets.UTF_8));
            if (parsed != null && parsed.isJsonObject()) {
                JsonElement m = parsed.getAsJsonObject().get("mappings");
                if (m != null && m.isJsonArray()) return m.getAsJsonArray();
            }
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.warn("Could not read " + file + " (" + e + "): it is treated as not a mapping file");
        }
        return null;
    }

    /** One lenient parse for JSON and JSON5 (comments, single quotes, unquoted keys); strips a BOM. */
    private static JsonElement parseLenient(String content) {
        if (content.startsWith("\uFEFF")) content = content.substring(1);
        // parseReader(JsonReader) reads leniently
        return JsonParser.parseReader(new JsonReader(new StringReader(content)));
    }

    /**
     * JSON5 allows a comma before a closing brace or bracket, Gson's lenient reader does not (before a bracket it
     * reads a null element, before a brace it fails): such commas are dropped. Strings and comments are left as
     * they are.
     */
    private static String dropTrailingCommas(String json) {
        StringBuilder out = new StringBuilder(json.length());
        int i = 0;
        int n = json.length();
        while (i < n) {
            char c = json.charAt(i);
            if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < n && json.charAt(end) != c) end += json.charAt(end) == '\\' ? 2 : 1;
                end = Math.min(end + 1, n);
                out.append(json, i, end);
                i = end;
            } else if (c == '/' && i + 1 < n && (json.charAt(i + 1) == '/' || json.charAt(i + 1) == '*')) {
                int end = skipComment(json, i);
                out.append(json, i, end);
                i = end;
            } else if (c == ',') {
                int next = i + 1;
                while (next < n) {
                    char d = json.charAt(next);
                    if (Character.isWhitespace(d)) {
                        next++;
                    } else if (d == '/' && next + 1 < n && (json.charAt(next + 1) == '/' || json.charAt(next + 1) == '*')) {
                        next = skipComment(json, next);
                    } else {
                        break;
                    }
                }
                if (next >= n || (json.charAt(next) != '}' && json.charAt(next) != ']')) out.append(c);
                i++;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** The index just after the {@code //} or block comment that starts at {@code start}. */
    private static int skipComment(String json, int start) {
        if (json.charAt(start + 1) == '/') {
            int end = json.indexOf('\n', start);
            return end < 0 ? json.length() : end;
        }
        int end = json.indexOf("*/", start + 2);
        return end < 0 ? json.length() : end + 2;
    }

    // ── Converting ──────────────────────────────────────────────────────

    private static List<JsonObject> convertAll(JsonObject root, Path legacyFile, boolean log) {
        List<JsonObject> result = new ArrayList<>();
        convertArray(root, DYNAMIC, false, legacyFile, log, result);
        convertArray(root, STATIC, true, legacyFile, log, result);
        return result;
    }

    private static void convertArray(
        JsonObject root, String name, boolean isStatic, Path legacyFile, boolean log, List<JsonObject> out
    ) {
        JsonElement arrayElement = root.get(name);
        if (arrayElement == null || arrayElement.isJsonNull()) return;
        if (!arrayElement.isJsonArray()) {
            if (log) AttributificationLogger.warn("Skipping \"" + name + "\" in " + legacyFile + ": it must be a list [ ... ]");
            return;
        }
        int index = 0;
        for (JsonElement elem : arrayElement.getAsJsonArray()) {
            index++;
            String where = name + " #" + index + " in " + displayName(legacyFile);
            // a trailing comma reads as a null element in lenient mode
            if (elem == null || elem.isJsonNull()) continue;
            if (!elem.isJsonObject()) {
                if (log) AttributificationLogger.warn("Skipping " + where + ": it is not a JSON object");
                continue;
            }
            try {
                JsonObject entry = convertEntry(elem.getAsJsonObject(), isStatic, where, log);
                if (entry != null) out.add(entry);
            } catch (RuntimeException e) {
                if (log) AttributificationLogger.warn("Skipping " + where + ": it could not be converted (" + e + ")");
            }
        }
    }

    /** {@code attributification/attributification.toml}: the file with its folder, which tells the candidates apart. */
    private static String displayName(Path file) {
        Path parent = file.getParent();
        return parent != null && parent.getFileName() != null
            ? parent.getFileName() + "/" + file.getFileName()
            : String.valueOf(file.getFileName());
    }

    /** Converts a single legacy entry; {@code null} if it has no source or no target. */
    private static JsonObject convertEntry(JsonObject old, boolean isStatic, String where, boolean log) {
        Set<String> unknown = new TreeSet<>(old.keySet());
        unknown.removeAll(KNOWN_KEYS);
        if (log && !unknown.isEmpty()) {
            AttributificationLogger.warn(where + ": the unknown keys " + unknown + " are left out of the converted mapping");
        }

        Set<String> sources = new LinkedHashSet<>();
        addAll(sources, old, "sourceAttribute", false);
        addAll(sources, old, "sources", false);
        List<String> targets = new ArrayList<>(new LinkedHashSet<>(collect(old, "targetAttribute", "targets")));
        if (sources.isEmpty() || targets.isEmpty()) {
            if (log) AttributificationLogger.warn("Skipping " + where + ": it has no " + (sources.isEmpty() ? "source (sourceAttribute)" : "target (targetAttribute)"));
            return null;
        }

        JsonObject entry = new JsonObject();
        List<String> comments = new ArrayList<>();
        if (sources.size() == 1) {
            entry.addProperty("source", sources.iterator().next());
        } else {
            entry.add("sources", toArray(sources));
        }
        if (targets.size() == 1) {
            entry.addProperty("target", targets.get(0));
        } else {
            entry.add("targets", toArray(targets));
        }
        Set<String> exclude = new LinkedHashSet<>();
        addAll(exclude, old, "exclude", false);
        if (!exclude.isEmpty()) entry.add("exclude", toArray(exclude));

        if (isStatic) {
            entry.addProperty("equivalence", 1.0);
            entry.addProperty("conversionEquivalence", 0.0);
            entry.addProperty("mode", "bidirectional");
            entry.addProperty("subtractValue", 0.0);
            entry.addProperty("operationConversion", "DEFAULT");
            comments.add("Converted from a legacy static mapping: it used to replace the attribute in the"
                + " registry (restart needed); now it converts modifiers at runtime");
        } else {
            // Determine mode from boolean flags; the first set flag wins, as before
            List<String> flags = new ArrayList<>();
            for (String flag : List.of("fullReplacement", "onlyVisualChange", "unidirectional")) {
                if (getBool(old, flag)) flags.add(flag);
            }
            String mode = flags.isEmpty() ? "bidirectional" : flags.get(0);

            double equivalence = getDouble(old, "equivalence", 1.0);
            double conversionEquivalence = getDouble(old, "conversionEquivalence", 0.0);
            if (equivalence == 0.0) {
                // 2.0.x accepted equivalence 0 when conversionEquivalence was set; now such a mapping is skipped.
                // onlyVisualChange never reads equivalence, and unidirectional reads it only as the fallback
                // divisor when conversionEquivalence is 0, so there 1.0 behaves exactly as 0 did.
                boolean unused = mode.equals("onlyVisualChange")
                    || (mode.equals("unidirectional") && conversionEquivalence != 0.0);
                if (unused) {
                    equivalence = 1.0;
                    comments.add("equivalence 0 replaced with 1.0: a " + mode + " mapping does not use it");
                } else {
                    if (log) AttributificationLogger.warn(where + " has equivalence 0: it is converted, but the new mapping is skipped until you set a non-zero equivalence");
                    comments.add("equivalence is 0, so this mapping is skipped; set a non-zero equivalence");
                }
            }
            entry.addProperty("equivalence", equivalence);
            entry.addProperty("conversionEquivalence", conversionEquivalence);
            entry.addProperty("mode", mode);
            if (flags.size() > 1) {
                if (log) AttributificationLogger.warn(where + " has several modes set " + flags + ": converted as " + mode + "; check that this is the intended one");
                comments.add("The legacy entry had several modes set " + flags + "; converted as " + mode);
            }

            entry.addProperty("subtractValue", getDouble(old, "subtractValue", 0.0));
            String op = getStr(old, "operationConversion", "DEFAULT").trim().toUpperCase(Locale.ROOT);
            try {
                op = OperationConversionType.valueOf(op).name();
            } catch (IllegalArgumentException e) {
                if (log) AttributificationLogger.warn(where + ": unknown operationConversion '" + op + "', converted as DEFAULT; set the intended one in the converted file");
                comments.add("Unknown legacy operationConversion '" + op + "' replaced with DEFAULT");
                op = OperationConversionType.DEFAULT.name();
            }
            entry.addProperty("operationConversion", op);
        }
        if (!comments.isEmpty()) entry.addProperty("_comment", String.join("; ", comments));
        return entry;
    }

    /** Values of a string or array key, comma-separated strings split, blanks dropped. */
    private static List<String> collect(JsonObject obj, String stringKey, String arrayKey) {
        Set<String> out = new LinkedHashSet<>();
        addAll(out, obj, stringKey, true);
        addAll(out, obj, arrayKey, false);
        return new ArrayList<>(out);
    }

    private static void addAll(Set<String> out, JsonObject obj, String key, boolean splitCommas) {
        JsonElement e = obj.get(key);
        if (e == null || e.isJsonNull()) return;
        List<JsonElement> values = new ArrayList<>();
        if (e.isJsonArray()) {
            e.getAsJsonArray().forEach(values::add);
        } else {
            values.add(e);
        }
        for (JsonElement v : values) {
            if (v == null || !v.isJsonPrimitive()) continue;
            String s = v.getAsString();
            for (String part : splitCommas ? s.split(",") : new String[] { s }) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
    }

    private static JsonArray toArray(Iterable<String> values) {
        JsonArray arr = new JsonArray();
        for (String v : values) arr.add(v);
        return arr;
    }

    /** Identity of a datapack mapping for merging: its sources and its targets. */
    private static String key(JsonObject mapping) {
        Set<String> sources = new TreeSet<>();
        addAll(sources, mapping, "source", false);
        addAll(sources, mapping, "sources", false);
        return sources + "->" + collect(mapping, "target", "targets");
    }

    // ── Writing ─────────────────────────────────────────────────────────

    private static void writeAtomically(Path target, String content) throws IOException {
        Path dir = target.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** {@code name_2.json}, {@code name_3.json}, ... next to the given file, the first that does not exist. */
    private static Path freeOutputName(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 2; ; n++) {
            Path candidate = file.resolveSibling(base + "_" + n + ext);
            if (!Files.exists(candidate)) return candidate;
        }
    }

    /** {@code <file>.converted} (e.g. {@code attributification.toml.converted}), or {@code .converted.2}, ... if that is taken. */
    private static Path freeConvertedName(Path legacyFile) {
        Path candidate = legacyFile.resolveSibling(legacyFile.getFileName() + CONVERTED_SUFFIX);
        for (int n = 2; Files.exists(candidate); n++) {
            candidate = legacyFile.resolveSibling(legacyFile.getFileName() + CONVERTED_SUFFIX + "." + n);
        }
        return candidate;
    }

    // ── Values ──────────────────────────────────────────────────────────

    private static String getStr(JsonObject obj, String key, String def) {
        JsonElement e = obj.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    /** A number of the entry; NaN or Infinity (the lenient parser reads them) throws, so the entry is skipped. */
    private static double getDouble(JsonObject obj, String key, double def) {
        JsonElement e = obj.get(key);
        double value = e != null && !e.isJsonNull() ? e.getAsDouble() : def;
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("'" + key + "' is " + value + ", not a finite number");
        }
        return value;
    }

    private static boolean getBool(JsonObject obj, String key) {
        JsonElement e = obj.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }
}
