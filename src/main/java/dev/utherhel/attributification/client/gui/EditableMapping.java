package dev.utherhel.attributification.client.gui;

//? if >=1.20.5 {
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.utherhel.attributification.attribute.CompiledMapping;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
//? if fabric {
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
//?}
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Mutable client-side model of a single mapping entry, plus (de)serialization
 * of the whole {@code {"mappings": [...]}} datapack file.
 * <p>
 * Mirrors the fields understood by
 * {@link dev.utherhel.attributification.attribute.MappingLoader}, including
 * {@code exclude}. Keys the editor does not know (comments, {@code _comment},
 * fields of a newer version) are kept from the file and written back in their
 * original place, so editing a file in-game never silently drops data.
 */
//? if fabric {
@Environment(EnvType.CLIENT)
//?}
final class EditableMapping {

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();

    /** Entry keys the editor writes itself; every other key is copied from the file. */
    private static final List<String> OWNED_KEYS = List.of(
        "source",
        "sources",
        "target",
        "targets",
        "exclude",
        "equivalence",
        "conversionEquivalence",
        "subtractValue",
        "mode",
        "operationConversion"
    );

    // ── Enums ─────────────────────────────────────────────────────────────

    enum Mode {
        BIDIRECTIONAL("bidirectional"),
        UNIDIRECTIONAL("unidirectional"),
        ONLY_VISUAL_CHANGE("onlyVisualChange"),
        FULL_REPLACEMENT("fullReplacement");

        final String id;

        Mode(String id) {
            this.id = id;
        }

        Component label() {
            return Component.translatable(
                "gui.attributification.mappings.mode." + id
            );
        }

        Component description() {
            return Component.translatable(
                "gui.attributification.mappings.mode." + id + ".desc"
            );
        }

        // Every spelling the loader accepts (full_replacement, FullReplacement, ...): CompiledMapping.canonical
        static Mode byId(String id) {
            String canonical = CompiledMapping.canonical(id, CompiledMapping.MODES);
            for (Mode m : values()) {
                if (m.id.equals(canonical)) return m;
            }
            return BIDIRECTIONAL;
        }
    }

    enum OpConversion {
        DEFAULT,
        ADDITION_TO_MULTIPLY_BASE,
        ADDITION_TO_MULTIPLY_TOTAL;

        Component label() {
            return Component.translatable(
                "gui.attributification.mappings.op." + name()
            );
        }

        static OpConversion byId(String id) {
            String canonical = CompiledMapping.canonical(id, CompiledMapping.OPERATIONS);
            for (OpConversion o : values()) {
                if (o.name().equals(canonical)) return o;
            }
            return DEFAULT;
        }
    }

    /** How an attribute ID typed into the editor looks to the server. */
    enum IdState {
        /** Nothing typed yet. */
        EMPTY,
        /** Not a {@code namespace:path} the loader accepts. */
        INVALID,
        /** Well-formed, but no registered attribute has this ID. */
        UNKNOWN,
        OK
    }

    // ── State ─────────────────────────────────────────────────────────────

    final List<String> sources = new ArrayList<>();
    final List<String> targets = new ArrayList<>();
    final List<String> exclude = new ArrayList<>();

    double equivalence = 1.0;
    double conversionEquivalence = 0.0;
    double subtractValue = 0.0;
    Mode mode = Mode.BIDIRECTIONAL;
    OpConversion operationConversion = OpConversion.DEFAULT;
    // The file's mode / operationConversion text when the loader does not know it (it skips the entry), else
    // null: written back unchanged and reported by problem() until another value is picked
    String unknownMode;
    String unknownOperation;

    /** The entry as read from the file: the source of unknown keys and of the key order. */
    private JsonObject raw = new JsonObject();

    EditableMapping() {
        sources.add("");
        targets.add("");
    }

    /** A deep copy, so a sub-screen can edit it and the change is applied only on Done. */
    EditableMapping copy() {
        EditableMapping c = new EditableMapping();
        c.sources.clear();
        c.targets.clear();
        c.sources.addAll(sources);
        c.targets.addAll(targets);
        c.exclude.addAll(exclude);
        c.equivalence = equivalence;
        c.conversionEquivalence = conversionEquivalence;
        c.subtractValue = subtractValue;
        c.mode = mode;
        c.operationConversion = operationConversion;
        c.unknownMode = unknownMode;
        c.unknownOperation = unknownOperation;
        c.raw = raw.deepCopy();
        return c;
    }

    // ── Display ───────────────────────────────────────────────────────────

    /** {@code source → target}, with placeholders for not-yet-filled slots. */
    Component summary() {
        Component src = describe(sources);
        Component dst = describe(targets);
        return Component.empty()
            .append(src)
            .append(
                Component.translatable(
                    "gui.attributification.mappings.summary_arrow"
                ).withStyle(ChatFormatting.DARK_GRAY)
            )
            .append(dst);
    }

    private static Component describe(List<String> values) {
        List<String> filled = clean(values);
        if (filled.isEmpty()) {
            return Component.translatable(
                "gui.attributification.mappings.unset"
            ).withStyle(ChatFormatting.RED);
        }
        Component first = Component.literal(shortId(filled.get(0)));
        if (filled.size() == 1) return first;
        return first.copy()
            .append(
                Component.translatable(
                    "gui.attributification.mappings.summary_more",
                    filled.size() - 1
                ).withStyle(ChatFormatting.GRAY)
            );
    }

    /** Drops the {@code minecraft:} namespace for compactness. */
    private static String shortId(String id) {
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    boolean isComplete() {
        return !clean(sources).isEmpty() && !clean(targets).isEmpty();
    }

    /** True for an entry with no IDs at all, such as a freshly added one. */
    boolean isBlank() {
        return (
            clean(sources).isEmpty() &&
            clean(targets).isEmpty() &&
            clean(exclude).isEmpty()
        );
    }

    /** Why the server would skip this entry's numbers, or {@code null} if they are fine. */
    Component numberProblem() {
        return numberProblem(equivalence, conversionEquivalence, subtractValue);
    }

    // Why the server would skip this entry: an attribute ID it cannot read, then the numbers; null if none
    Component problem() {
        Component ids = idProblem();
        if (ids != null) return ids;
        if (unknownMode != null) {
            return Component.translatable("gui.attributification.mappings.invalid.mode", unknownMode);
        }
        if (unknownOperation != null) {
            return Component.translatable("gui.attributification.mappings.invalid.operation", unknownOperation);
        }
        return numberProblem();
    }

    // The first ID that is not a valid 'namespace:path' for the loader (CompiledMapping.isValidId), or null
    Component idProblem() {
        for (List<String> ids : List.of(sources, targets, exclude)) {
            for (String id : clean(ids)) {
                if (!CompiledMapping.isValidId(id)) {
                    return Component.translatable("gui.attributification.mappings.invalid.id", id);
                }
            }
        }
        return null;
    }

    /**
     * The numeric checks of {@code MappingLoader}: every value must be a finite
     * number, and {@code equivalence} must not be 0 (whatever
     * {@code conversionEquivalence} holds).
     */
    static Component numberProblem(
        double equivalence,
        double conversionEquivalence,
        double subtractValue
    ) {
        if (
            !Double.isFinite(equivalence) ||
            !Double.isFinite(conversionEquivalence) ||
            !Double.isFinite(subtractValue)
        ) {
            return Component.translatable(
                "gui.attributification.mappings.invalid.number"
            );
        }
        if (equivalence == 0.0) {
            return Component.translatable(
                "gui.attributification.mappings.invalid.equivalence_zero"
            );
        }
        return null;
    }

    /**
     * Classifies a typed attribute ID. Wildcards ({@code spell_power:*}) are
     * valid and never reported as unknown, since they match several IDs.
     *
     * @param known the registered attribute IDs, empty while they are not loaded yet
     */
    static IdState idState(String value, Set<String> known) {
        String id = value == null ? "" : value.trim();
        if (id.isEmpty()) return IdState.EMPTY;
        if (
            id.indexOf(':') <= 0 ||
            ResourceLocation.tryParse(id.replace('*', 'x')) == null
        ) {
            return IdState.INVALID;
        }
        if (id.indexOf('*') >= 0 || known.isEmpty() || known.contains(id)) {
            return IdState.OK;
        }
        return IdState.UNKNOWN;
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    static List<String> clean(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v == null) continue;
            String trimmed = v.trim();
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return out;
    }

    /** Human-friendly double rendering: {@code 1.0}, {@code 0.25}, {@code 12.5}. */
    static String format(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1.0E7) {
            return String.format(Locale.ROOT, "%.1f", value);
        }
        return Double.toString(value);
    }

    /** Parses a typed number; {@code null} for empty, malformed or non-finite text. */
    static Double parseNumber(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) return null;
        try {
            double value = Double.parseDouble(trimmed);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    // ── Parsing ───────────────────────────────────────────────────────────

    /**
     * Parses the root object of a mappings file; it is kept as the template
     * that {@link #serializeFile} writes the entries back into.
     *
     * @throws com.google.gson.JsonParseException on malformed JSON
     */
    static JsonObject parseRoot(String json) {
        JsonObject root = GSON.fromJson(json, JsonObject.class);
        return root == null ? new JsonObject() : root;
    }

    /**
     * Reads the entries of a parsed file. Returns at least one (blank) entry
     * so the editor always has something to show.
     */
    static List<EditableMapping> parseEntries(JsonObject root) {
        List<EditableMapping> result = new ArrayList<>();
        if (root != null && root.get("mappings") instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element instanceof JsonObject obj) {
                    result.add(parseEntry(obj));
                }
            }
        }
        if (result.isEmpty()) result.add(new EditableMapping());
        return result;
    }

    private static EditableMapping parseEntry(JsonObject obj) {
        EditableMapping m = new EditableMapping();
        m.sources.clear();
        m.targets.clear();
        m.raw = obj.deepCopy();

        readIds(obj, "sources", "source", false, m.sources);
        readIds(obj, "targets", "target", true, m.targets);
        readStringOrArray(obj, "exclude", m.exclude);

        if (m.sources.isEmpty()) m.sources.add("");
        if (m.targets.isEmpty()) m.targets.add("");

        m.equivalence = readDouble(obj, "equivalence", 1.0);
        m.conversionEquivalence = readDouble(obj, "conversionEquivalence", 0.0);
        m.subtractValue = readDouble(obj, "subtractValue", 0.0);
        String modeText = readString(obj, "mode", "bidirectional");
        m.mode = Mode.byId(modeText);
        m.unknownMode = unknownText(modeText, CompiledMapping.MODES);
        String operationText = readString(obj, "operationConversion", "DEFAULT");
        m.operationConversion = OpConversion.byId(operationText);
        m.unknownOperation = unknownText(operationText, CompiledMapping.OPERATIONS);
        return m;
    }

    /**
     * Reads both the array form ({@code sources}) and the single-string form
     * ({@code source}); like the loader, only {@code target} is split on commas.
     */
    private static void readIds(
        JsonObject obj,
        String arrayKey,
        String singleKey,
        boolean commaSeparated,
        List<String> out
    ) {
        // Either key may hold a string or an array (MappingLoader.readIds reads both); only the single
        // key of targets is split on commas
        readStringOrArray(obj, arrayKey, out);
        List<String> single = new ArrayList<>();
        if (obj.get(singleKey) instanceof JsonArray) {
            readArray(obj, singleKey, single);
        } else {
            single.add(readString(obj, singleKey, ""));
        }
        for (String value : single) {
            for (String part : commaSeparated ? value.split(",") : new String[] {value}) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
    }

    private static void readArray(
        JsonObject obj,
        String key,
        List<String> out
    ) {
        if (obj.get(key) instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element.isJsonPrimitive()) {
                    String value = element.getAsString().trim();
                    if (!value.isEmpty()) out.add(value);
                }
            }
        }
    }

    // A string or an array of strings under key, never split on commas
    private static void readStringOrArray(JsonObject obj, String key, List<String> out) {
        if (obj.get(key) instanceof JsonArray) {
            readArray(obj, key, out);
            return;
        }
        String value = readString(obj, key, "").trim();
        if (!value.isEmpty()) out.add(value);
    }

    // The text when it is none of the spellings the loader accepts, else null; blank means the default
    private static String unknownText(String text, List<String> allowed) {
        if (text == null || text.isBlank()) return null;
        return CompiledMapping.canonical(text, allowed) == null ? text : null;
    }

    private static String readString(JsonObject obj, String key, String def) {
        JsonElement e = obj.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static double readDouble(JsonObject obj, String key, double def) {
        JsonElement e = obj.get(key);
        if (e == null || !e.isJsonPrimitive()) return def;
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    // ── Serialization ─────────────────────────────────────────────────────

    /** Serializes the file, skipping incomplete entries the loader would reject. */
    static String serializeFile(JsonObject root, List<EditableMapping> entries) {
        return write(root, entries, true);
    }

    /** Every entry, incomplete ones included: compared to tell whether there is unsaved work. */
    static String snapshot(JsonObject root, List<EditableMapping> entries) {
        return write(root, entries, false);
    }

    /** How many entries {@link #serializeFile} writes. */
    static int countComplete(List<EditableMapping> entries) {
        int count = 0;
        for (EditableMapping m : entries) {
            if (m.isComplete()) count++;
        }
        return count;
    }

    /** Entries that have some IDs but are missing a source or a target, so they are not saved. */
    static int countIncomplete(List<EditableMapping> entries) {
        int count = 0;
        for (EditableMapping m : entries) {
            if (!m.isComplete() && !m.isBlank()) count++;
        }
        return count;
    }

    private static String write(
        JsonObject template,
        List<EditableMapping> entries,
        boolean completeOnly
    ) {
        JsonArray array = new JsonArray();
        for (EditableMapping m : entries) {
            if (!completeOnly || m.isComplete()) array.add(m.toJson());
        }
        // Other root keys (a file comment, say) stay where they were.
        JsonObject root = new JsonObject();
        boolean written = false;
        if (template != null) {
            for (Map.Entry<String, JsonElement> e : template.entrySet()) {
                if (e.getKey().equals("mappings")) {
                    root.add("mappings", array);
                    written = true;
                } else {
                    root.add(e.getKey(), e.getValue().deepCopy());
                }
            }
        }
        if (!written) root.add("mappings", array);
        return GSON.toJson(root);
    }

    private JsonObject toJson() {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, JsonElement> e : raw.entrySet()) {
            if (OWNED_KEYS.contains(e.getKey())) {
                writeOwned(obj, e.getKey());
            } else {
                obj.add(e.getKey(), e.getValue().deepCopy());
            }
        }
        for (String key : OWNED_KEYS) writeOwned(obj, key);
        return obj;
    }

    /** Writes the field behind {@code key}, once: later calls for the same field do nothing. */
    private void writeOwned(JsonObject obj, String key) {
        switch (key) {
            case "source", "sources" -> {
                if (!obj.has("source") && !obj.has("sources")) {
                    writeIds(obj, "source", "sources", clean(sources));
                }
            }
            case "target", "targets" -> {
                if (!obj.has("target") && !obj.has("targets")) {
                    writeIds(obj, "target", "targets", clean(targets));
                }
            }
            case "exclude" -> {
                List<String> cleanExclude = clean(exclude);
                if (!obj.has("exclude") && !cleanExclude.isEmpty()) {
                    JsonArray array = new JsonArray();
                    cleanExclude.forEach(array::add);
                    obj.add("exclude", array);
                }
            }
            case "equivalence" -> {
                if (!obj.has(key)) obj.addProperty(key, equivalence);
            }
            case "conversionEquivalence" -> {
                if (!obj.has(key)) obj.addProperty(key, conversionEquivalence);
            }
            case "subtractValue" -> {
                if (!obj.has(key)) obj.addProperty(key, subtractValue);
            }
            case "mode" -> {
                if (!obj.has(key)) obj.addProperty(key, unknownMode != null ? unknownMode : mode.id);
            }
            case "operationConversion" -> {
                if (!obj.has(key)) {
                    obj.addProperty(key, unknownOperation != null ? unknownOperation : operationConversion.name());
                }
            }
            default -> {}
        }
    }

    /** Writes a single value as a string, multiple values as an array. */
    private static void writeIds(
        JsonObject obj,
        String singleKey,
        String arrayKey,
        List<String> values
    ) {
        if (values.size() == 1) {
            obj.addProperty(singleKey, values.get(0));
        } else {
            JsonArray array = new JsonArray();
            values.forEach(array::add);
            obj.add(arrayKey, array);
        }
    }
}
//?} else {
/*import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.utherhel.attributification.attribute.CompiledMapping;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/^*
 * Mutable client-side model of a single mapping entry, plus (de)serialization
 * of the whole {@code {"mappings": [...]}} datapack file.
 * <p>
 * Mirrors the fields understood by
 * {@link dev.utherhel.attributification.attribute.MappingLoader}, including
 * {@code exclude}. Keys the editor does not know (comments, {@code _comment},
 * fields of a newer version) are kept from the file and written back in their
 * original place, so editing a file in-game never silently drops data.
 ^/
final class EditableMapping {

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();

    /^* Entry keys the editor writes itself; every other key is copied from the file. ^/
    private static final List<String> OWNED_KEYS = List.of(
        "source",
        "sources",
        "target",
        "targets",
        "exclude",
        "equivalence",
        "conversionEquivalence",
        "subtractValue",
        "mode",
        "operationConversion"
    );

    // ── Enums ─────────────────────────────────────────────────────────────

    enum Mode {
        BIDIRECTIONAL("bidirectional"),
        UNIDIRECTIONAL("unidirectional"),
        ONLY_VISUAL_CHANGE("onlyVisualChange"),
        FULL_REPLACEMENT("fullReplacement");

        final String id;

        Mode(String id) {
            this.id = id;
        }

        Component label() {
            return Component.translatable(
                "gui.attributification.mappings.mode." + id
            );
        }

        Component description() {
            return Component.translatable(
                "gui.attributification.mappings.mode." + id + ".desc"
            );
        }

        // Every spelling the loader accepts (full_replacement, FullReplacement, ...): CompiledMapping.canonical
        static Mode byId(String id) {
            String canonical = CompiledMapping.canonical(id, CompiledMapping.MODES);
            for (Mode m : values()) {
                if (m.id.equals(canonical)) return m;
            }
            return BIDIRECTIONAL;
        }
    }

    enum OpConversion {
        DEFAULT,
        ADDITION_TO_MULTIPLY_BASE,
        ADDITION_TO_MULTIPLY_TOTAL;

        Component label() {
            return Component.translatable(
                "gui.attributification.mappings.op." + name()
            );
        }

        static OpConversion byId(String id) {
            String canonical = CompiledMapping.canonical(id, CompiledMapping.OPERATIONS);
            for (OpConversion o : values()) {
                if (o.name().equals(canonical)) return o;
            }
            return DEFAULT;
        }
    }

    /^* How an attribute ID typed into the editor looks to the server. ^/
    enum IdState {
        /^* Nothing typed yet. ^/
        EMPTY,
        /^* Not a {@code namespace:path} the loader accepts. ^/
        INVALID,
        /^* Well-formed, but no registered attribute has this ID. ^/
        UNKNOWN,
        OK
    }

    // ── State ─────────────────────────────────────────────────────────────

    final List<String> sources = new ArrayList<>();
    final List<String> targets = new ArrayList<>();
    final List<String> exclude = new ArrayList<>();

    double equivalence = 1.0;
    double conversionEquivalence = 0.0;
    double subtractValue = 0.0;
    Mode mode = Mode.BIDIRECTIONAL;
    OpConversion operationConversion = OpConversion.DEFAULT;
    // The file's mode / operationConversion text when the loader does not know it (it skips the entry), else
    // null: written back unchanged and reported by problem() until another value is picked
    String unknownMode;
    String unknownOperation;

    /^* The entry as read from the file: the source of unknown keys and of the key order. ^/
    private JsonObject raw = new JsonObject();

    EditableMapping() {
        sources.add("");
        targets.add("");
    }

    /^* A deep copy, so a sub-screen can edit it and the change is applied only on Done. ^/
    EditableMapping copy() {
        EditableMapping c = new EditableMapping();
        c.sources.clear();
        c.targets.clear();
        c.sources.addAll(sources);
        c.targets.addAll(targets);
        c.exclude.addAll(exclude);
        c.equivalence = equivalence;
        c.conversionEquivalence = conversionEquivalence;
        c.subtractValue = subtractValue;
        c.mode = mode;
        c.operationConversion = operationConversion;
        c.unknownMode = unknownMode;
        c.unknownOperation = unknownOperation;
        c.raw = raw.deepCopy();
        return c;
    }

    // ── Display ───────────────────────────────────────────────────────────

    /^* {@code source → target}, with placeholders for not-yet-filled slots. ^/
    Component summary() {
        Component src = describe(sources);
        Component dst = describe(targets);
        return Component.empty()
            .append(src)
            .append(
                Component.translatable(
                    "gui.attributification.mappings.summary_arrow"
                ).withStyle(ChatFormatting.DARK_GRAY)
            )
            .append(dst);
    }

    private static Component describe(List<String> values) {
        List<String> filled = clean(values);
        if (filled.isEmpty()) {
            return Component.translatable(
                "gui.attributification.mappings.unset"
            ).withStyle(ChatFormatting.RED);
        }
        Component first = Component.literal(shortId(filled.get(0)));
        if (filled.size() == 1) return first;
        return first.copy()
            .append(
                Component.translatable(
                    "gui.attributification.mappings.summary_more",
                    filled.size() - 1
                ).withStyle(ChatFormatting.GRAY)
            );
    }

    /^* Drops the {@code minecraft:} namespace for compactness. ^/
    private static String shortId(String id) {
        return id.startsWith("minecraft:") ? id.substring(10) : id;
    }

    boolean isComplete() {
        return !clean(sources).isEmpty() && !clean(targets).isEmpty();
    }

    /^* True for an entry with no IDs at all, such as a freshly added one. ^/
    boolean isBlank() {
        return (
            clean(sources).isEmpty() &&
            clean(targets).isEmpty() &&
            clean(exclude).isEmpty()
        );
    }

    /^* Why the server would skip this entry's numbers, or {@code null} if they are fine. ^/
    Component numberProblem() {
        return numberProblem(equivalence, conversionEquivalence, subtractValue);
    }

    // Why the server would skip this entry: an attribute ID it cannot read, then the numbers; null if none
    Component problem() {
        Component ids = idProblem();
        if (ids != null) return ids;
        if (unknownMode != null) {
            return Component.translatable("gui.attributification.mappings.invalid.mode", unknownMode);
        }
        if (unknownOperation != null) {
            return Component.translatable("gui.attributification.mappings.invalid.operation", unknownOperation);
        }
        return numberProblem();
    }

    // The first ID that is not a valid 'namespace:path' for the loader (CompiledMapping.isValidId), or null
    Component idProblem() {
        for (List<String> ids : List.of(sources, targets, exclude)) {
            for (String id : clean(ids)) {
                if (!CompiledMapping.isValidId(id)) {
                    return Component.translatable("gui.attributification.mappings.invalid.id", id);
                }
            }
        }
        return null;
    }

    /^*
     * The numeric checks of {@code MappingLoader}: every value must be a finite
     * number, and {@code equivalence} must not be 0 (whatever
     * {@code conversionEquivalence} holds).
     ^/
    static Component numberProblem(
        double equivalence,
        double conversionEquivalence,
        double subtractValue
    ) {
        if (
            !Double.isFinite(equivalence) ||
            !Double.isFinite(conversionEquivalence) ||
            !Double.isFinite(subtractValue)
        ) {
            return Component.translatable(
                "gui.attributification.mappings.invalid.number"
            );
        }
        if (equivalence == 0.0) {
            return Component.translatable(
                "gui.attributification.mappings.invalid.equivalence_zero"
            );
        }
        return null;
    }

    /^*
     * Classifies a typed attribute ID. Wildcards ({@code spell_power:*}) are
     * valid and never reported as unknown, since they match several IDs.
     *
     * @param known the registered attribute IDs, empty while they are not loaded yet
     ^/
    static IdState idState(String value, Set<String> known) {
        String id = value == null ? "" : value.trim();
        if (id.isEmpty()) return IdState.EMPTY;
        if (
            id.indexOf(':') <= 0 ||
            ResourceLocation.tryParse(id.replace('*', 'x')) == null
        ) {
            return IdState.INVALID;
        }
        if (id.indexOf('*') >= 0 || known.isEmpty() || known.contains(id)) {
            return IdState.OK;
        }
        return IdState.UNKNOWN;
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    static List<String> clean(List<String> values) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (v == null) continue;
            String trimmed = v.trim();
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return out;
    }

    /^* Human-friendly double rendering: {@code 1.0}, {@code 0.25}, {@code 12.5}. ^/
    static String format(double value) {
        if (value == Math.rint(value) && Math.abs(value) < 1.0E7) {
            return String.format(Locale.ROOT, "%.1f", value);
        }
        return Double.toString(value);
    }

    /^* Parses a typed number; {@code null} for empty, malformed or non-finite text. ^/
    static Double parseNumber(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) return null;
        try {
            double value = Double.parseDouble(trimmed);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    // ── Parsing ───────────────────────────────────────────────────────────

    /^*
     * Parses the root object of a mappings file; it is kept as the template
     * that {@link #serializeFile} writes the entries back into.
     *
     * @throws com.google.gson.JsonParseException on malformed JSON
     ^/
    static JsonObject parseRoot(String json) {
        JsonObject root = GSON.fromJson(json, JsonObject.class);
        return root == null ? new JsonObject() : root;
    }

    /^*
     * Reads the entries of a parsed file. Returns at least one (blank) entry
     * so the editor always has something to show.
     ^/
    static List<EditableMapping> parseEntries(JsonObject root) {
        List<EditableMapping> result = new ArrayList<>();
        if (root != null && root.get("mappings") instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element instanceof JsonObject obj) {
                    result.add(parseEntry(obj));
                }
            }
        }
        if (result.isEmpty()) result.add(new EditableMapping());
        return result;
    }

    private static EditableMapping parseEntry(JsonObject obj) {
        EditableMapping m = new EditableMapping();
        m.sources.clear();
        m.targets.clear();
        m.raw = obj.deepCopy();

        readIds(obj, "sources", "source", false, m.sources);
        readIds(obj, "targets", "target", true, m.targets);
        readStringOrArray(obj, "exclude", m.exclude);

        if (m.sources.isEmpty()) m.sources.add("");
        if (m.targets.isEmpty()) m.targets.add("");

        m.equivalence = readDouble(obj, "equivalence", 1.0);
        m.conversionEquivalence = readDouble(obj, "conversionEquivalence", 0.0);
        m.subtractValue = readDouble(obj, "subtractValue", 0.0);
        String modeText = readString(obj, "mode", "bidirectional");
        m.mode = Mode.byId(modeText);
        m.unknownMode = unknownText(modeText, CompiledMapping.MODES);
        String operationText = readString(obj, "operationConversion", "DEFAULT");
        m.operationConversion = OpConversion.byId(operationText);
        m.unknownOperation = unknownText(operationText, CompiledMapping.OPERATIONS);
        return m;
    }

    /^*
     * Reads both the array form ({@code sources}) and the single-string form
     * ({@code source}); like the loader, only {@code target} is split on commas.
     ^/
    private static void readIds(
        JsonObject obj,
        String arrayKey,
        String singleKey,
        boolean commaSeparated,
        List<String> out
    ) {
        // Either key may hold a string or an array (MappingLoader.readIds reads both); only the single
        // key of targets is split on commas
        readStringOrArray(obj, arrayKey, out);
        List<String> single = new ArrayList<>();
        if (obj.get(singleKey) instanceof JsonArray) {
            readArray(obj, singleKey, single);
        } else {
            single.add(readString(obj, singleKey, ""));
        }
        for (String value : single) {
            for (String part : commaSeparated ? value.split(",") : new String[] {value}) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
    }

    private static void readArray(
        JsonObject obj,
        String key,
        List<String> out
    ) {
        if (obj.get(key) instanceof JsonArray array) {
            for (JsonElement element : array) {
                if (element.isJsonPrimitive()) {
                    String value = element.getAsString().trim();
                    if (!value.isEmpty()) out.add(value);
                }
            }
        }
    }

    // A string or an array of strings under key, never split on commas
    private static void readStringOrArray(JsonObject obj, String key, List<String> out) {
        if (obj.get(key) instanceof JsonArray) {
            readArray(obj, key, out);
            return;
        }
        String value = readString(obj, key, "").trim();
        if (!value.isEmpty()) out.add(value);
    }

    // The text when it is none of the spellings the loader accepts, else null; blank means the default
    private static String unknownText(String text, List<String> allowed) {
        if (text == null || text.isBlank()) return null;
        return CompiledMapping.canonical(text, allowed) == null ? text : null;
    }

    private static String readString(JsonObject obj, String key, String def) {
        JsonElement e = obj.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : def;
    }

    private static double readDouble(JsonObject obj, String key, double def) {
        JsonElement e = obj.get(key);
        if (e == null || !e.isJsonPrimitive()) return def;
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    // ── Serialization ─────────────────────────────────────────────────────

    /^* Serializes the file, skipping incomplete entries the loader would reject. ^/
    static String serializeFile(JsonObject root, List<EditableMapping> entries) {
        return write(root, entries, true);
    }

    /^* Every entry, incomplete ones included: compared to tell whether there is unsaved work. ^/
    static String snapshot(JsonObject root, List<EditableMapping> entries) {
        return write(root, entries, false);
    }

    /^* How many entries {@link #serializeFile} writes. ^/
    static int countComplete(List<EditableMapping> entries) {
        int count = 0;
        for (EditableMapping m : entries) {
            if (m.isComplete()) count++;
        }
        return count;
    }

    /^* Entries that have some IDs but are missing a source or a target, so they are not saved. ^/
    static int countIncomplete(List<EditableMapping> entries) {
        int count = 0;
        for (EditableMapping m : entries) {
            if (!m.isComplete() && !m.isBlank()) count++;
        }
        return count;
    }

    private static String write(
        JsonObject template,
        List<EditableMapping> entries,
        boolean completeOnly
    ) {
        JsonArray array = new JsonArray();
        for (EditableMapping m : entries) {
            if (!completeOnly || m.isComplete()) array.add(m.toJson());
        }
        // Other root keys (a file comment, say) stay where they were.
        JsonObject root = new JsonObject();
        boolean written = false;
        if (template != null) {
            for (Map.Entry<String, JsonElement> e : template.entrySet()) {
                if (e.getKey().equals("mappings")) {
                    root.add("mappings", array);
                    written = true;
                } else {
                    root.add(e.getKey(), e.getValue().deepCopy());
                }
            }
        }
        if (!written) root.add("mappings", array);
        return GSON.toJson(root);
    }

    private JsonObject toJson() {
        JsonObject obj = new JsonObject();
        for (Map.Entry<String, JsonElement> e : raw.entrySet()) {
            if (OWNED_KEYS.contains(e.getKey())) {
                writeOwned(obj, e.getKey());
            } else {
                obj.add(e.getKey(), e.getValue().deepCopy());
            }
        }
        for (String key : OWNED_KEYS) writeOwned(obj, key);
        return obj;
    }

    /^* Writes the field behind {@code key}, once: later calls for the same field do nothing. ^/
    private void writeOwned(JsonObject obj, String key) {
        switch (key) {
            case "source", "sources" -> {
                if (!obj.has("source") && !obj.has("sources")) {
                    writeIds(obj, "source", "sources", clean(sources));
                }
            }
            case "target", "targets" -> {
                if (!obj.has("target") && !obj.has("targets")) {
                    writeIds(obj, "target", "targets", clean(targets));
                }
            }
            case "exclude" -> {
                List<String> cleanExclude = clean(exclude);
                if (!obj.has("exclude") && !cleanExclude.isEmpty()) {
                    JsonArray array = new JsonArray();
                    cleanExclude.forEach(array::add);
                    obj.add("exclude", array);
                }
            }
            case "equivalence" -> {
                if (!obj.has(key)) obj.addProperty(key, equivalence);
            }
            case "conversionEquivalence" -> {
                if (!obj.has(key)) obj.addProperty(key, conversionEquivalence);
            }
            case "subtractValue" -> {
                if (!obj.has(key)) obj.addProperty(key, subtractValue);
            }
            case "mode" -> {
                if (!obj.has(key)) obj.addProperty(key, unknownMode != null ? unknownMode : mode.id);
            }
            case "operationConversion" -> {
                if (!obj.has(key)) {
                    obj.addProperty(key, unknownOperation != null ? unknownOperation : operationConversion.name());
                }
            }
            default -> {}
        }
    }

    /^* Writes a single value as a string, multiple values as an array. ^/
    private static void writeIds(
        JsonObject obj,
        String singleKey,
        String arrayKey,
        List<String> values
    ) {
        if (values.size() == 1) {
            obj.addProperty(singleKey, values.get(0));
        } else {
            JsonArray array = new JsonArray();
            values.forEach(array::add);
            obj.add(arrayKey, array);
        }
    }
}
*///?}
