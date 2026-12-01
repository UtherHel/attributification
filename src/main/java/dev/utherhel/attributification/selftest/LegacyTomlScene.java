package dev.utherhel.attributification.selftest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.utherhel.attributification.config.LegacyMappingConverter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;

/**
 * Scene "legacy_toml": the 2.0.x config conversion of {@link LegacyMappingConverter} on files written to a temporary
 * folder (no world needed). 2.0.x kept its Fzzy Config file at {@code config/attributification/attributification.toml};
 * issue #2 is a Forge 1.20.1 user whose mappings were not found there. The cases: that very file, a hand-edited TOML
 * with the rest of the syntax and static mappings, a JSON5 and a TOML file at once (merged without duplicates into an
 * existing output), and a broken TOML that must be left alone.
 */
final class LegacyTomlScene {

    /** config/attributification/attributification.toml of issue #2 (Forge 1.20.1, Attributification 2.0.5). */
    private static final String ISSUE_2 = """
        # Don't change this! Version used to track needed updates.
        version = 3
        # Static mappings - registry aliasing at startup (requires restart)
        staticMappings = [  ]

        # Debug and logging configuration

        [debug]
        # Logging level: NONE, ERRORS, WARNINGS, ALL
        logLevel = "ERRORS"

        # Dynamic mappings - runtime attribute conversion (reloadable)

        [[dynamicMappings]]
        # Source attribute
        sourceAttribute = "l2damagetracker:crit_damage"
        # Target attribute (comma-separated for fallback)
        targetAttribute = "attributeslib:crit_damage"
        # Virtual display multiplier
        equivalence = 1.0
        # Modifier conversion divisor (0 = use equivalence)
        conversionEquivalence = 0.0
        # Direct redirection (no virtual value)
        unidirectional = false
        # Visual rename only
        onlyVisualChange = false
        # Freeze source, only target works
        fullReplacement = true
        # Subtract from target for display
        subtractValue = 0.0
        # Operation conversion
        operationConversion = "DEFAULT"

        [[dynamicMappings]]
        # Source attribute
        sourceAttribute = "attributeslib:fire_damage"
        # Target attribute (comma-separated for fallback)
        targetAttribute = "lhmiracleroad:flame_attribute_damage"
        # Virtual display multiplier
        equivalence = 1.0
        # Modifier conversion divisor (0 = use equivalence)
        conversionEquivalence = 0.0
        # Direct redirection (no virtual value)
        unidirectional = false
        # Visual rename only
        onlyVisualChange = false
        # Freeze source, only target works
        fullReplacement = true
        # Subtract from target for display
        subtractValue = 0.0
        # Operation conversion
        operationConversion = "DEFAULT"
        """;

    private static final String HAND_EDITED = """
        # a hand-edited 2.0.x config: every TOML form the converter must read
        version = 3
        staticMappings = [
          { sourceAttribute = "mod_a:inline", targetAttribute = 'mod_b:inline' }, # an inline table
        ]

        [debug]
        logLevel = 'ALL' # a comment after a value

        [[dynamicMappings]]
        sourceAttribute = "apothic_attributes:crit_chance"
        targetAttribute = "critical_strike:chance"
        equivalence = 1.0
        conversionEquivalence = 0.0
        unidirectional = false
        onlyVisualChange = false
        fullReplacement = false
        subtractValue = 0.0
        operationConversion = "DEFAULT"

        [[dynamicMappings]]
        "sourceAttribute" = 'mod_c:visual'
        targetAttribute = "mod_d:a, mod_d:b"
        equivalence = 0
        onlyVisualChange = true
        subtractValue = 1_0
        operationConversion = "addition_to_multiply_base"

        [[dynamicMappings]]
        # no target: skipped with a warning
        sourceAttribute = "mod_e:no_target"

        [[staticMappings]]
        sourceAttribute = "mod_a:static_src"
        targetAttribute = "mod_b:static_dst"
        """;

    private static final String JSON5 = """
        {
          // the same config as JSON5
          version: 3,
          staticMappings: [],
          dynamicMappings: [
            { sourceAttribute: 'l2damagetracker:crit_damage', targetAttribute: 'attributeslib:crit_damage', fullReplacement: true, },
            { sourceAttribute: "mod_x:a", targetAttribute: "mod_y:b", unidirectional: true, equivalence: 0, conversionEquivalence: 2 },
          ],
        }
        """;

    private LegacyTomlScene() {
    }

    static void server(Script<MinecraftServer> s) {
        if (!s.scene("legacy_toml")) return;
        s.check("issue_2_toml", srv -> inTempDir(LegacyTomlScene::issue2))
            .check("toml_syntax_and_static", srv -> inTempDir(LegacyTomlScene::handEdited))
            .check("json5_and_toml_merged", srv -> inTempDir(LegacyTomlScene::merged))
            .check("broken_toml_left_alone", srv -> inTempDir(LegacyTomlScene::broken));
    }

    // ---------------------------------------------------------------- cases

    private static String issue2(Path dir) throws IOException {
        Path config = dir.resolve("config");
        Path legacy = write(config.resolve("attributification/attributification.toml"), ISSUE_2);
        Path out = dir.resolve("out/legacy_converted.json");
        String r = counts(config, out, 2, 2);
        if (r != null) return r;
        JsonArray m = mappings(out);
        if (m.size() != 2) return "the output holds " + m.size() + " mappings, expected 2: " + m;
        r = entry(m.get(0), "l2damagetracker:crit_damage", "attributeslib:crit_damage", "fullReplacement", 1.0, 0.0, "DEFAULT");
        if (r == null) r = entry(m.get(1), "attributeslib:fire_damage", "lhmiracleroad:flame_attribute_damage", "fullReplacement", 1.0, 0.0, "DEFAULT");
        if (r == null) r = renamed(legacy, "attributification.toml.converted");
        if (r != null) return r;
        int again = LegacyMappingConverter.countLegacyMappings(config);
        return again == 0 ? null : "still " + again + " legacy mappings after the conversion";
    }

    private static String handEdited(Path dir) throws IOException {
        Path config = dir.resolve("config");
        Path legacy = write(config.resolve("attributification.toml"), HAND_EDITED);
        Path out = dir.resolve("out/legacy_converted.json");
        String r = counts(config, out, 4, 4);
        if (r != null) return r;
        JsonArray m = mappings(out);
        if (m.size() != 4) return "the output holds " + m.size() + " mappings, expected 4: " + m;
        r = entry(m.get(0), "apothic_attributes:crit_chance", "critical_strike:chance", "bidirectional", 1.0, 0.0, "DEFAULT");
        if (r != null) return r;
        JsonObject visual = m.get(1).getAsJsonObject();
        if (!"mod_c:visual".equals(str(visual, "source")) || !"onlyVisualChange".equals(str(visual, "mode"))) {
            return "the second mapping is not mod_c:visual onlyVisualChange: " + visual;
        }
        JsonElement targets = visual.get("targets");
        if (targets == null || !targets.isJsonArray() || !List.of("mod_d:a", "mod_d:b").equals(strings(targets.getAsJsonArray()))) {
            return "the comma-separated target was not split into [mod_d:a, mod_d:b]: " + visual;
        }
        if (num(visual, "equivalence") != 1.0) return "equivalence 0 of an onlyVisualChange mapping was not replaced with 1.0: " + visual;
        if (num(visual, "subtractValue") != 10.0) return "subtractValue 1_0 did not read as 10: " + visual;
        if (!"ADDITION_TO_MULTIPLY_BASE".equals(str(visual, "operationConversion"))) return "operationConversion not normalised: " + visual;
        r = entry(m.get(2), "mod_a:inline", "mod_b:inline", "bidirectional", 1.0, 0.0, "DEFAULT");
        if (r == null) r = entry(m.get(3), "mod_a:static_src", "mod_b:static_dst", "bidirectional", 1.0, 0.0, "DEFAULT");
        if (r != null) return r;
        if (!m.get(3).getAsJsonObject().has("_comment")) return "a converted static mapping has no _comment: " + m.get(3);
        return renamed(legacy, "attributification.toml.converted");
    }

    private static String merged(Path dir) throws IOException {
        Path config = dir.resolve("config");
        Path toml = write(config.resolve("attributification/attributification.toml"), ISSUE_2);
        Path json5 = write(config.resolve("attributification.json5"), JSON5);
        Path out = write(dir.resolve("out/legacy_converted.json"),
            "{\"mappings\": [{\"source\": \"attributeslib:fire_damage\", \"target\": \"lhmiracleroad:flame_attribute_damage\", \"mode\": \"fullReplacement\"}]}");
        // crit_damage is in both files, fire_damage already in the output: 3 distinct, 2 of them new
        String r = counts(config, out, 3, 3);
        if (r != null) return r;
        JsonArray m = mappings(out);
        if (m.size() != 3) return "the output holds " + m.size() + " mappings, expected 3 (1 kept + 2 new): " + m;
        r = entry(m.get(1), "l2damagetracker:crit_damage", "attributeslib:crit_damage", "fullReplacement", 1.0, 0.0, "DEFAULT");
        if (r == null) r = entry(m.get(2), "mod_x:a", "mod_y:b", "unidirectional", 1.0, 2.0, "DEFAULT");
        if (r == null) r = renamed(toml, "attributification.toml.converted");
        if (r == null) r = renamed(json5, "attributification.json5.converted");
        return r;
    }

    private static String broken(Path dir) throws IOException {
        Path config = dir.resolve("config");
        Path legacy = write(config.resolve("attributification/attributification.toml"),
            "[[dynamicMappings]]\nsourceAttribute = \"a:b\ntargetAttribute = \"c:d\"\n");
        Path out = dir.resolve("out/legacy_converted.json");
        int count = LegacyMappingConverter.countLegacyMappings(config);
        if (count != 0) return "counted " + count + " mappings in a TOML with an unclosed string";
        int n = LegacyMappingConverter.convertAndSave(config, out);
        if (n != 0) return "converted " + n + " mappings from a TOML with an unclosed string";
        if (!Files.isRegularFile(legacy)) return "the broken TOML was renamed or removed";
        return Files.exists(out) ? "an output was written for a broken TOML" : null;
    }

    // ---------------------------------------------------------------- helpers

    private interface Case {
        String run(Path dir) throws IOException;
    }

    private static String inTempDir(Case c) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("attributification-legacy");
            return c.run(dir);
        } catch (IOException | RuntimeException e) {
            return "threw " + Report.describe(e);
        } finally {
            if (dir != null) deleteTree(dir);
        }
    }

    private static String counts(Path config, Path out, int expectedCount, int expectedConverted) {
        int count = LegacyMappingConverter.countLegacyMappings(config);
        if (count != expectedCount) return "countLegacyMappings = " + count + ", expected " + expectedCount;
        int n = LegacyMappingConverter.convertAndSave(config, out);
        return n == expectedConverted ? null : "convertAndSave = " + n + ", expected " + expectedConverted;
    }

    private static String entry(JsonElement e, String source, String target, String mode, double equivalence,
                                double conversionEquivalence, String operation) {
        JsonObject o = e.getAsJsonObject();
        if (!source.equals(str(o, "source")) || !target.equals(str(o, "target"))) {
            return "expected " + source + " -> " + target + ", got " + o;
        }
        if (!mode.equals(str(o, "mode"))) return source + ": mode " + str(o, "mode") + ", expected " + mode;
        if (num(o, "equivalence") != equivalence) return source + ": equivalence " + num(o, "equivalence") + ", expected " + equivalence;
        if (num(o, "conversionEquivalence") != conversionEquivalence) {
            return source + ": conversionEquivalence " + num(o, "conversionEquivalence") + ", expected " + conversionEquivalence;
        }
        if (num(o, "subtractValue") != 0.0) return source + ": subtractValue " + num(o, "subtractValue") + ", expected 0";
        return operation.equals(str(o, "operationConversion")) ? null
            : source + ": operationConversion " + str(o, "operationConversion") + ", expected " + operation;
    }

    private static String renamed(Path legacy, String convertedName) {
        if (Files.exists(legacy)) return legacy.getFileName() + " was not renamed after the conversion";
        return Files.isRegularFile(legacy.resolveSibling(convertedName)) ? null : "no " + convertedName + " next to the converted file";
    }

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static JsonArray mappings(Path out) throws IOException {
        if (!Files.isRegularFile(out)) return new JsonArray();
        JsonElement root = JsonParser.parseString(Files.readString(out, StandardCharsets.UTF_8));
        JsonElement m = root.isJsonObject() ? root.getAsJsonObject().get("mappings") : null;
        return m != null && m.isJsonArray() ? m.getAsJsonArray() : new JsonArray();
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static double num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsDouble() : Double.NaN;
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new java.util.ArrayList<>();
        for (JsonElement e : array) out.add(e.getAsString());
        return out;
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // a leftover in the temp folder does not fail the scene
                }
            });
        } catch (IOException ignored) {
            // same
        }
    }
}
