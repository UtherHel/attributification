package dev.utherhel.attributification.attribute;

import dev.utherhel.attributification.config.AttributeMappingEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable record of a compiled attribute mapping from a datapack JSON file.
 * <p>
 * Supports multiple source patterns (with {@code *} wildcards), multiple target
 * attributes (fallback order), and exclusion patterns.
 * <p>
 * The constructor drops {@code null} and blank IDs from the lists and normalizes the spelling of
 * {@code mode} and {@code operationConversion} ("full_replacement" and "FullReplacement" become
 * "fullReplacement"); it never rejects anything. Whether the values make sense is answered by
 * {@link #problem()}, {@link #valueError()} and {@link #idError()}.
 *
 * @param sources              Source patterns (e.g. ["spell_power:*"]). Supports {@code *} as wildcard.
 * @param targets              Target attributes in fallback order (e.g. ["irons_spellbooks:fire_spell_power"])
 * @param exclude              Exclusion patterns — IDs matching these will NOT be unified
 * @param equivalence          Virtual display multiplier (default 1.0)
 * @param conversionEquivalence Modifier conversion divisor (0 = use equivalence)
 * @param mode                 Mapping mode: bidirectional, unidirectional, onlyVisualChange, fullReplacement
 * @param subtractValue        Value subtracted from target before equivalence (default 0.0)
 * @param operationConversion  Operation conversion type (DEFAULT, ADDITION_TO_MULTIPLY_BASE, ADDITION_TO_MULTIPLY_TOTAL)
 */
public record CompiledMapping(
    List<String> sources,
    List<String> targets,
    List<String> exclude,
    double equivalence,
    double conversionEquivalence,
    String mode,
    double subtractValue,
    String operationConversion
) {
    /** The mapping modes, in their canonical spelling. */
    public static final List<String> MODES = List.of(
        "bidirectional", "unidirectional", "onlyVisualChange", "fullReplacement"
    );
    /** The operation conversions, in their canonical spelling. */
    public static final List<String> OPERATIONS = List.of(
        "DEFAULT", "ADDITION_TO_MULTIPLY_BASE", "ADDITION_TO_MULTIPLY_TOTAL"
    );

    public CompiledMapping {
        sources = cleanIds(sources);
        targets = cleanIds(targets);
        exclude = cleanIds(exclude);
        if (mode == null || mode.isBlank()) mode = "bidirectional";
        String canonicalMode = canonical(mode, MODES);
        if (canonicalMode != null) mode = canonicalMode;
        if (
            operationConversion == null || operationConversion.isBlank()
        ) operationConversion = "DEFAULT";
        String canonicalOperation = canonical(operationConversion, OPERATIONS);
        if (canonicalOperation != null) operationConversion = canonicalOperation;
    }

    /** An immutable copy without nulls and blank entries (List.copyOf alone throws on a null). */
    private static List<String> cleanIds(List<String> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        List<String> out = new ArrayList<>(ids.size());
        for (String id : ids) {
            if (id != null && !id.isBlank()) out.add(id);
        }
        return List.copyOf(out);
    }

    /**
     * The canonical spelling of {@code value} among {@code allowed}, ignoring case, spaces, '-' and '_';
     * null when it is none of them.
     */
    public static String canonical(String value, List<String> allowed) {
        if (value == null) return null;
        String key = squash(value);
        for (String option : allowed) {
            if (squash(option).equals(key)) return option;
        }
        return null;
    }

    private static String squash(String value) {
        return value.replace("_", "").replace("-", "").replace(" ", "").toLowerCase(Locale.ROOT);
    }

    /**
     * True for a well-formed {@code namespace:path} attribute ID; each {@code *} (a wildcard) stands for
     * a run of valid characters.
     */
    public static boolean isValidId(String id) {
        if (id == null || id.isEmpty()) return false;
        int colon = id.indexOf(':');
        if (colon <= 0 || colon == id.length() - 1) return false;
        try {
            return ResourceLocation.tryParse(id.replace('*', 'a')) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Why the mapping cannot be used, or null when it can: {@link #idError()}, then {@link #valueError()}. */
    public String problem() {
        String ids = idError();
        return ids != null ? ids : valueError();
    }

    /** Why the IDs of the mapping cannot be used, or null when they can. */
    public String idError() {
        if (sources.isEmpty()) return "it has no source";
        if (targets.isEmpty()) return "it has no target";
        for (List<String> ids : List.of(sources, targets, exclude)) {
            for (String id : ids) {
                if (!isValidId(id)) return "'" + id + "' is not a valid 'namespace:path' attribute ID";
            }
        }
        return null;
    }

    /** Why the numbers, the mode or the operation conversion cannot be used, or null when they can. */
    public String valueError() {
        if (
            !Double.isFinite(equivalence) ||
            !Double.isFinite(conversionEquivalence) ||
            !Double.isFinite(subtractValue)
        ) {
            return "equivalence, conversionEquivalence and subtractValue must be finite numbers (not NaN or Infinity)";
        }
        if (equivalence == 0.0) {
            // Attribute values are multiplied by equivalence and, when conversionEquivalence is left
            // at 0, item bonuses are divided by it.
            return "equivalence is 0, so values would be multiplied (or divided) by 0. Set it to a non-zero number, e.g. 1.0";
        }
        if (!MODES.contains(mode)) {
            return "unknown mode '" + mode + "'; use one of " + String.join(", ", MODES);
        }
        if (!OPERATIONS.contains(operationConversion)) {
            return "unknown operationConversion '" + operationConversion + "'; use one of " +
                String.join(", ", OPERATIONS);
        }
        return null;
    }

    /**
     * Returns the primary source (first in list, or empty string).
     */
    public String primarySource() {
        return sources.isEmpty() ? "" : sources.get(0);
    }

    /**
     * Returns the primary target (first in list, or empty string).
     */
    public String primaryTarget() {
        return targets.isEmpty() ? "" : targets.get(0);
    }

    /**
     * Converts this compiled mapping to an {@link AttributeMappingEntry} for use
     * with the existing runtime system.
     */
    public AttributeMappingEntry toEntry() {
        boolean unidirectional = "unidirectional".equals(mode);
        boolean onlyVisualChange = "onlyVisualChange".equals(mode);
        boolean fullReplacement = "fullReplacement".equals(mode);

        // Join multiple targets as comma-separated for backward compat
        String targetStr = String.join(", ", targets);

        return new AttributeMappingEntry(
            primarySource(),
            targetStr,
            equivalence,
            conversionEquivalence,
            unidirectional,
            onlyVisualChange,
            fullReplacement,
            subtractValue,
            operationConversion,
            new ArrayList<>(sources),
            new ArrayList<>(exclude)
        );
    }
}
