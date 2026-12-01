package dev.utherhel.attributification.attribute;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the raw mappings parsed from datapacks into the concrete, conflict-free
 * set the runtime uses.
 * <p>
 * Four things happen here, in order:
 * <ol>
 *   <li><b>Validation</b> — malformed entries are dropped with a reason; one bad
 *       mapping never stops the others from loading.</li>
 *   <li><b>Wildcard expansion</b> — {@code spell_power:*} becomes one mapping per
 *       registered attribute, with each {@code *} captured from the source and
 *       substituted into the target.</li>
 *   <li><b>Cycle removal</b> — if A converts to B while B converts back to A,
 *       both mappings are dropped so each attribute keeps its own value.</li>
 *   <li><b>Chain flattening</b> — A→B→C collapses to A→C, but only where that is
 *       provably equivalent (see {@link #isPureAlias}).</li>
 * </ol>
 * At runtime a mapping converts into its first <em>registered</em> target (the others are
 * fallbacks for mods that are not installed), so cycles and chains are judged by that effective
 * target, not by every listed one.
 */
public final class MappingCompiler {

    /** Guards against a pathological chain even after cycles are removed. */
    private static final int MAX_CHAIN_DEPTH = 16;

    /** How many duplicate-source lines are written before the rest are only counted. */
    private static final int MAX_DUPLICATE_LINES = 10;

    private MappingCompiler() {}

    /** A concrete mapping and whether it came from a wildcard source (explicit ones take priority). */
    private record Candidate(CompiledMapping mapping, boolean fromWildcard) {}

    /**
     * @param raw         mappings as parsed from datapack JSON
     * @param knownIds    every registered attribute ID, used to expand wildcards
     * @param log         receives one line per diagnostic
     * @return concrete mappings, free of wildcards, self-references and cycles
     */
    public static List<CompiledMapping> compile(
        List<CompiledMapping> raw,
        Collection<String> knownIds,
        Consumer<String> log
    ) {
        return compile(raw, knownIds, log, log);
    }

    /**
     * @param problems receives what is most likely a mistake (a typo in an ID, an impossible wildcard)
     * @param waiting  receives what only waits for a mod that is not installed (expected in a modpack)
     */
    public static List<CompiledMapping> compile(
        List<CompiledMapping> raw,
        Collection<String> knownIds,
        Consumer<String> problems,
        Consumer<String> waiting
    ) {
        // Sorted, so that expansion and every log line come out in the same order on each load.
        Set<String> sorted = new TreeSet<>();
        if (knownIds != null) {
            for (String id : knownIds) {
                if (id != null) sorted.add(id);
            }
        }
        List<String> orderedKnown = List.copyOf(sorted);
        Set<String> known = new HashSet<>(orderedKnown);
        Set<String> namespaces = namespaces(orderedKnown);

        List<Candidate> expanded = expandAll(
            raw == null ? List.of() : raw, orderedKnown, known, namespaces, problems, waiting
        );
        Map<String, CompiledMapping> bySource = indexBySource(expanded, problems);
        removeCycles(bySource, known, problems);
        flattenChains(bySource, known, problems);
        warnUnknownIds(bySource, known, namespaces, problems, waiting);
        return List.copyOf(bySource.values());
    }

    /** The namespaces of the registered attributes: a mod whose namespace is absent is not installed. */
    public static Set<String> namespaces(Collection<String> knownIds) {
        Set<String> out = new HashSet<>();
        for (String id : knownIds) {
            if (id == null) continue;
            int colon = id.indexOf(':');
            if (colon > 0) out.add(id.substring(0, colon));
        }
        return out;
    }

    private static String namespaceOf(String id) {
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon) : "";
    }

    // ── 1–2. Validation and wildcard expansion ────────────────────────────

    private static List<Candidate> expandAll(
        List<CompiledMapping> raw,
        List<String> orderedKnown,
        Set<String> known,
        Set<String> namespaces,
        Consumer<String> log,
        Consumer<String> waiting
    ) {
        List<Candidate> out = new ArrayList<>();
        for (CompiledMapping mapping : raw) {
            if (mapping == null) {
                log.accept("Skipping an empty mapping entry");
                continue;
            }
            // Isolated per mapping: whatever is wrong with one of them must not stop the reload.
            try {
                String reason = mapping.valueError();
                if (reason != null) {
                    log.accept("Skipping mapping " + describe(mapping) + ": " + reason);
                    continue;
                }
                if (mapping.sources().isEmpty() || mapping.targets().isEmpty()) {
                    log.accept("Skipping mapping " + describe(mapping) + ": it needs a source and a target");
                    continue;
                }
                warnUnknownSources(mapping, known, namespaces, log);
                warnExcludeWithoutWildcard(mapping, log);
                for (String source : mapping.sources()) {
                    if (!isValidId(source, "source", log)) continue;
                    if (wildcardCount(source) == 0) {
                        List<String> targets = concreteTargets(mapping, source, log);
                        if (!targets.isEmpty()) {
                            out.add(new Candidate(withSourceAndTargets(mapping, source, targets), false));
                        }
                        continue;
                    }
                    for (CompiledMapping concrete : expandWildcard(mapping, source, orderedKnown, namespaces, log, waiting)) {
                        out.add(new Candidate(concrete, true));
                    }
                }
            } catch (RuntimeException e) {
                log.accept("Skipping mapping " + describe(mapping) + " because of an internal error (" + e + "); please report it");
            }
        }
        return out;
    }

    /**
     * Expands one wildcard source pattern against the registry.
     * <p>
     * Every {@code *} in the source captures a run of characters, and the n-th
     * capture replaces the n-th {@code *} in each target — so
     * {@code spell_power:* → irons_spellbooks:*_spell_power} maps {@code fire}
     * onto {@code fire_spell_power}. A target that cannot be filled in is skipped
     * on its own; the other targets of the mapping still apply.
     */
    private static List<CompiledMapping> expandWildcard(
        CompiledMapping mapping,
        String source,
        List<String> orderedKnown,
        Set<String> namespaces,
        Consumer<String> log,
        Consumer<String> waiting
    ) {
        int sourceWildcards = wildcardCount(source);

        // A target without wildcards is a legitimate many-to-one merge; a target
        // with a different count cannot be filled in and is a config error.
        List<String> usableTargets = new ArrayList<>();
        for (String target : mapping.targets()) {
            int targetWildcards = wildcardCount(target);
            if (targetWildcards != 0 && targetWildcards != sourceWildcards) {
                log.accept(
                    "Skipping target '" +
                        target +
                        "' of source '" +
                        source +
                        "': the source has " +
                        sourceWildcards +
                        " wildcard(s) but the target has " +
                        targetWildcards +
                        ". Use the same number of * in the target, or none"
                );
                continue;
            }
            usableTargets.add(target);
        }
        if (usableTargets.isEmpty()) return List.of();

        Pattern pattern = compileGlob(source);
        List<Pattern> excludes = new ArrayList<>();
        for (String exclude : mapping.exclude()) {
            excludes.add(compileGlob(exclude));
        }

        List<CompiledMapping> out = new ArrayList<>();
        int excluded = 0;
        int invalidTargets = 0;
        String invalidExample = null;
        for (String id : orderedKnown) {
            Matcher matcher = pattern.matcher(id);
            if (!matcher.matches()) continue;
            if (matchesAny(excludes, id)) {
                excluded++;
                continue;
            }

            List<String> captures = new ArrayList<>(matcher.groupCount());
            for (int g = 1; g <= matcher.groupCount(); g++) {
                captures.add(matcher.group(g));
            }

            Set<String> targets = new LinkedHashSet<>();
            for (String target : usableTargets) {
                String concrete = substitute(target, captures);
                if (!CompiledMapping.isValidId(concrete)) {
                    invalidTargets++;
                    if (invalidExample == null) invalidExample = id + " → " + concrete;
                    continue;
                }
                // A pattern that maps an attribute onto itself is a no-op, not
                // an error — it just means this ID is outside the conversion.
                if (!concrete.equals(id)) targets.add(concrete);
            }
            if (!targets.isEmpty()) {
                out.add(withSourceAndTargets(mapping, id, new ArrayList<>(targets)));
            }
        }

        if (invalidTargets > 0) {
            log.accept(
                "Skipping " + invalidTargets + " target(s) of wildcard source '" + source +
                    "' that are not valid attribute IDs, e.g. '" + invalidExample + "'. Check the target pattern"
            );
        }
        if (out.isEmpty()) {
            String ns = namespaceOf(source);
            boolean modAbsent = !orderedKnown.isEmpty() && !ns.contains("*") && !namespaces.contains(ns);
            (modAbsent ? waiting : log).accept(
                "Wildcard source '" +
                    source +
                    "' matches no registered attribute" +
                    (excluded > 0 ? " (" + excluded + " excluded)" : "") +
                    (modAbsent ? ": no mod with the namespace '" + ns + "' is installed, so it waits for one" : ": check the pattern")
            );
        }
        return out;
    }

    /**
     * A source that is not registered although its mod is installed is almost always a typo, unless
     * another source of the same mapping is registered: a mapping may list an attribute under the IDs
     * of several game versions ("minecraft:generic.luck" and "minecraft:luck").
     */
    private static void warnUnknownSources(
        CompiledMapping mapping,
        Set<String> known,
        Set<String> namespaces,
        Consumer<String> log
    ) {
        if (known.isEmpty()) return;
        List<String> typos = new ArrayList<>();
        for (String source : mapping.sources()) {
            if (wildcardCount(source) > 0 || known.contains(source)) return;
            if (namespaces.contains(namespaceOf(source))) typos.add(source);
        }
        if (!typos.isEmpty()) {
            log.accept("Source " + String.join(", ", typos) + " of mapping " + describe(mapping) + " is not a registered" +
                " attribute although its mod is installed: check the spelling");
        }
    }

    /** {@code exclude} only filters what a wildcard source matches; next to concrete sources it does nothing. */
    private static void warnExcludeWithoutWildcard(CompiledMapping mapping, Consumer<String> log) {
        if (mapping.exclude().isEmpty()) return;
        for (String source : mapping.sources()) {
            if (wildcardCount(source) > 0) return;
        }
        log.accept(
            "Mapping " + describe(mapping) + " has \"exclude\", which only filters wildcard (*) sources," +
                " so it does nothing here. Remove it or use a wildcard source"
        );
    }

    /** Drops targets that point back at the source (those convert nothing) and repeated targets. */
    private static List<String> concreteTargets(
        CompiledMapping mapping,
        String source,
        Consumer<String> log
    ) {
        Set<String> targets = new LinkedHashSet<>();
        for (String target : mapping.targets()) {
            if (wildcardCount(target) > 0) {
                log.accept(
                    "Skipping target '" +
                        target +
                        "': it uses a wildcard but source '" +
                        source +
                        "' does not, so there is nothing to put in its place. Remove the * from the target or add one to the source"
                );
                continue;
            }
            if (!isValidId(target, "target", log)) continue;
            if (target.equals(source)) {
                log.accept(
                    "Ignoring target '" +
                        source +
                        "': it is the same as the source, and an attribute cannot convert into itself. Remove that target"
                );
                continue;
            }
            targets.add(target);
        }
        return new ArrayList<>(targets);
    }

    // ── 3. Cycles ─────────────────────────────────────────────────────────

    /**
     * Removes every mapping that takes part in a conversion cycle.
     * <p>
     * Two datapacks can disagree — one converting A into B while the other
     * converts B back into A. Applying either direction would be arbitrary, and
     * applying both would feed each attribute into the other, so both mappings
     * are dropped and the two attributes are left to work independently.
     * <p>
     * Each mapping converts into exactly one attribute (its effective target), so the
     * graph has at most one outgoing edge per node: a walk that meets a node of the
     * current walk again has found a cycle (exactly a strongly connected component of
     * more than one node), while a walk that meets a finished node has not — two
     * chains joining at a shared target (A→B→D, A→C→D) are not a cycle.
     */
    private static void removeCycles(
        Map<String, CompiledMapping> bySource,
        Set<String> known,
        Consumer<String> log
    ) {
        Map<String, String> next = new HashMap<>();
        for (Map.Entry<String, CompiledMapping> entry : bySource.entrySet()) {
            String target = effectiveTarget(entry.getValue(), known);
            if (target != null && !target.equals(entry.getKey()) && bySource.containsKey(target)) {
                next.put(entry.getKey(), target);
            }
        }

        final int onWalk = 1;
        final int done = 2;
        Map<String, Integer> color = new HashMap<>(); // absent: not visited yet
        Set<String> inCycle = new TreeSet<>();

        for (String start : bySource.keySet()) {
            if (color.containsKey(start)) continue;
            List<String> walk = new ArrayList<>();
            String node = start;
            while (node != null && !color.containsKey(node)) {
                color.put(node, onWalk);
                walk.add(node);
                node = next.get(node);
            }
            if (node != null && color.get(node) == onWalk) {
                inCycle.addAll(walk.subList(walk.indexOf(node), walk.size()));
            }
            for (String visited : walk) color.put(visited, done);
        }

        if (inCycle.isEmpty()) return;

        for (String source : inCycle) {
            bySource.remove(source);
        }
        log.accept(
            "Dropping " +
                inCycle.size() +
                " mapping(s) that convert into each other in a loop: " +
                String.join(", ", inCycle) +
                ". These attributes are left unconverted; remove one direction of the loop"
        );
    }

    /**
     * The target the runtime converts into: the first registered one
     * (see {@code AttributeUtils#getFirstAvailableAttribute}). Without a registry to look at,
     * the first listed target; null when none of them is registered (the mapping does nothing).
     */
    private static String effectiveTarget(CompiledMapping mapping, Set<String> known) {
        if (known.isEmpty()) return mapping.targets().isEmpty() ? null : mapping.targets().get(0);
        for (String target : mapping.targets()) {
            if (known.contains(target)) return target;
        }
        return null;
    }

    // ── 4. Chain flattening ───────────────────────────────────────────────

    /**
     * Rewrites A→B to A→C when B→C is a pure alias.
     * <p>
     * Only alias hops are collapsed because the conversion is not composable in
     * general: {@code subtractValue} does not distribute across two hops, and an
     * operation conversion only fires on {@code ADD_VALUE}, so a second one
     * would never apply. Chains that carry real conversion are reported instead
     * of being silently mis-composed.
     * <p>
     * Only the effective target of A is followed, and it is replaced by B's whole
     * (resolved) target list, fallbacks included, so A keeps converting into
     * whatever B would convert into. Repeated targets are dropped.
     */
    private static void flattenChains(
        Map<String, CompiledMapping> bySource,
        Set<String> known,
        Consumer<String> log
    ) {
        Map<String, List<String>> resolved = new HashMap<>();
        Set<String> reported = new HashSet<>();
        Map<String, List<String>> changes = new LinkedHashMap<>();

        for (Map.Entry<String, CompiledMapping> entry : bySource.entrySet()) {
            List<String> targets = resolve(
                entry.getKey(), bySource, known, resolved, new HashSet<>(), reported, log, 0
            );
            if (!targets.equals(entry.getValue().targets())) changes.put(entry.getKey(), targets);
        }
        for (Map.Entry<String, List<String>> change : changes.entrySet()) {
            String source = change.getKey();
            bySource.put(source, withSourceAndTargets(bySource.get(source), source, change.getValue()));
        }
    }

    private static List<String> resolve(
        String source,
        Map<String, CompiledMapping> bySource,
        Set<String> known,
        Map<String, List<String>> resolved,
        Set<String> inProgress,
        Set<String> reported,
        Consumer<String> log,
        int depth
    ) {
        List<String> done = resolved.get(source);
        if (done != null) return done;
        CompiledMapping mapping = bySource.get(source);
        inProgress.add(source);

        String followed = effectiveTarget(mapping, known);
        Set<String> out = new LinkedHashSet<>();
        for (String target : mapping.targets()) {
            CompiledMapping next = target.equals(followed) ? bySource.get(target) : null;
            if (next == null || inProgress.contains(target) || effectiveTarget(next, known) == null) {
                out.add(target);
                continue;
            }
            if (!isPureAlias(next)) {
                if (reported.add(source + "->" + target)) {
                    log.accept(
                        "'" +
                            source +
                            "' converts into '" +
                            target +
                            "', which converts further into '" +
                            effectiveTarget(next, known) +
                            "' with its own numbers: only the first step is applied. To convert '" +
                            source + "' into '" + effectiveTarget(next, known) + "', map it there directly"
                    );
                }
                out.add(target);
                continue;
            }
            if (depth >= MAX_CHAIN_DEPTH) {
                if (reported.add(source + "->depth")) {
                    log.accept(
                        "The chain of renames starting at '" + source + "' is longer than " + MAX_CHAIN_DEPTH +
                            " steps: it is followed only up to '" + target + "'. Map '" + source + "' to its final attribute directly"
                    );
                }
                out.add(target);
                continue;
            }
            out.addAll(resolve(target, bySource, known, resolved, inProgress, reported, log, depth + 1));
        }
        out.remove(source);

        inProgress.remove(source);
        List<String> list = out.isEmpty() ? mapping.targets() : List.copyOf(out);
        resolved.put(source, list);
        return list;
    }

    /**
     * True when a mapping only renames an attribute — no scaling, no offset, no
     * operation change — so substituting its target changes nothing else.
     */
    private static boolean isPureAlias(CompiledMapping mapping) {
        // conversionEquivalence 0 means "fall back to equivalence" (see
        // AttributeMappingEntry#getConversionEquivalence), so both read as 1.
        double conversion = mapping.conversionEquivalence() == 0.0
            ? mapping.equivalence()
            : mapping.conversionEquivalence();
        return (
            mapping.equivalence() == 1.0 &&
            conversion == 1.0 &&
            mapping.subtractValue() == 0.0 &&
            "bidirectional".equals(mapping.mode()) &&
            "DEFAULT".equals(mapping.operationConversion())
        );
    }

    // ── Diagnostics ───────────────────────────────────────────────────────

    /**
     * Warns about targets that are not registered, without dropping them.
     * <p>
     * A modpack normally ships mappings for mods it does not all have installed,
     * so a missing target is expected rather than broken — but it is also what a
     * typo looks like, and silence makes the two indistinguishable.
     */
    private static void warnUnknownIds(
        Map<String, CompiledMapping> bySource,
        Set<String> known,
        Set<String> namespaces,
        Consumer<String> log,
        Consumer<String> waiting
    ) {
        if (known.isEmpty()) return;
        int waitingCount = 0;
        for (Map.Entry<String, CompiledMapping> entry : bySource.entrySet()) {
            String source = entry.getKey();
            CompiledMapping mapping = entry.getValue();
            boolean sourceKnown = known.contains(source);
            // An unregistered target whose mod is installed is almost always a typo, when no other
            // (fallback) target is registered; one whose namespace is absent just waits for that mod.
            boolean anyTarget = false;
            List<String> typos = new ArrayList<>();
            for (String target : mapping.targets()) {
                if (known.contains(target)) anyTarget = true;
                else if (namespaces.contains(namespaceOf(target))) typos.add(target);
            }
            if (!anyTarget && !typos.isEmpty() && sourceKnown) {
                log.accept("Target " + String.join(", ", typos) + " of '" + source + "' is not a registered attribute" +
                    " although its mod is installed: check the spelling");
            }
            // Counted only when the cause is a mod that is not installed, not a typo reported above.
            boolean sourceWaits = !sourceKnown && !namespaces.contains(namespaceOf(source));
            boolean targetsWait = sourceKnown && !anyTarget && typos.isEmpty();
            if (sourceWaits || targetsWait) waitingCount++;
        }
        if (waitingCount > 0) {
            waiting.accept(waitingCount + " mapping(s) wait for mods that are not installed" +
                " (their source or every target is not registered); they do nothing until then");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    /**
     * One mapping per source. A mapping written for that exact source beats one that a wildcard
     * produced; between two of the same kind the later one (later datapack) wins. Identical
     * duplicates are not reported, and past {@link #MAX_DUPLICATE_LINES} the rest are only counted.
     */
    private static Map<String, CompiledMapping> indexBySource(
        List<Candidate> candidates,
        Consumer<String> log
    ) {
        Map<String, Candidate> chosen = new LinkedHashMap<>();
        int duplicates = 0;
        for (Candidate candidate : candidates) {
            String source = candidate.mapping().primarySource();
            Candidate previous = chosen.get(source);
            if (previous == null) {
                chosen.put(source, candidate);
                continue;
            }
            if (previous.mapping().equals(candidate.mapping())) {
                chosen.put(source, new Candidate(
                    candidate.mapping(), previous.fromWildcard() && candidate.fromWildcard()
                ));
                continue;
            }
            if (previous.fromWildcard() != candidate.fromWildcard()) {
                // The explicit one is an intended override of what the wildcard would do.
                if (previous.fromWildcard()) chosen.put(source, candidate);
                continue;
            }
            chosen.put(source, candidate);
            if (duplicates++ < MAX_DUPLICATE_LINES) {
                log.accept(
                    "Two mappings convert '" +
                        source +
                        "': the one into '" +
                        candidate.mapping().primaryTarget() +
                        "' (later datapack or file) replaces the one into '" +
                        previous.mapping().primaryTarget() +
                        "'. Remove one of them if this is not intended"
                );
            }
        }
        if (duplicates > MAX_DUPLICATE_LINES) {
            log.accept(
                "... and " + (duplicates - MAX_DUPLICATE_LINES) +
                    " more duplicate mapping(s) (the later datapack or file wins)"
            );
        }

        Map<String, CompiledMapping> bySource = new LinkedHashMap<>();
        for (Map.Entry<String, Candidate> entry : chosen.entrySet()) {
            bySource.put(entry.getKey(), entry.getValue().mapping());
        }
        return bySource;
    }

    private static CompiledMapping withSourceAndTargets(
        CompiledMapping mapping,
        String source,
        List<String> targets
    ) {
        return new CompiledMapping(
            List.of(source),
            targets,
            mapping.exclude(),
            mapping.equivalence(),
            mapping.conversionEquivalence(),
            mapping.mode(),
            mapping.subtractValue(),
            mapping.operationConversion()
        );
    }

    private static String describe(CompiledMapping mapping) {
        return "'" + mapping.primarySource() + "' → '" + mapping.primaryTarget() + "'";
    }

    private static boolean isValidId(
        String id,
        String role,
        Consumer<String> log
    ) {
        if (CompiledMapping.isValidId(id)) return true;
        log.accept(
            "Skipping " + role + " '" + id + "': it is not a valid attribute ID. Use the form namespace:path, e.g. minecraft:armor"
        );
        return false;
    }

    private static int wildcardCount(String value) {
        int count = 0;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) == '*') count++;
        }
        return count;
    }

    /** Replaces the n-th {@code *} with the n-th captured group. */
    private static String substitute(String target, List<String> captures) {
        if (captures.isEmpty() || target.indexOf('*') < 0) return target;
        StringBuilder sb = new StringBuilder(target.length());
        int index = 0;
        for (int i = 0; i < target.length(); i++) {
            char c = target.charAt(i);
            if (c == '*' && index < captures.size()) {
                sb.append(captures.get(index++));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean matchesAny(List<Pattern> patterns, String id) {
        for (Pattern pattern : patterns) {
            if (pattern.matcher(id).matches()) return true;
        }
        return false;
    }

    /**
     * Compiles a glob into an anchored regex where each {@code *} is a capturing group of at least
     * one character.
     * <p>
     * The groups are reluctant ({@code (.+?)}): when a source has several wildcards and the split is
     * ambiguous, each earlier {@code *} takes as little as it can and the last one takes the rest —
     * {@code a:*_*} on {@code a:x_y_z} captures {@code x} and {@code y_z}. With a single wildcard
     * the anchors make the capture the same either way.
     */
    static Pattern compileGlob(String glob) {
        StringBuilder sb = new StringBuilder("^");
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (literal.length() > 0) {
                    sb.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                sb.append("(.+?)");
            } else {
                literal.append(c);
            }
        }
        if (literal.length() > 0) sb.append(Pattern.quote(literal.toString()));
        sb.append('$');
        return Pattern.compile(sb.toString());
    }
}
