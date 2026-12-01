package dev.utherhel.attributification.util;

import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
//? if >=1.20.5 {
import net.minecraft.core.Holder;
//?}
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.ai.attributes.Attribute;

/**
 * Per-attribute redirect decisions for the attribute map / instance mixins, cached per attribute and
 * recomputed when {@link Attributifaction#getAttributeUnifierVersion()} changes (every unifier replacement),
 * so an attribute without a mapping costs one map lookup instead of id lookups and wildcard matching.
 * <p>
 * Attributes are {@code Holder<Attribute>} (1.20.5+) or {@code Attribute} (older); they are kept as
 * {@code Object} so this class serves both.
 */
public final class AttributeRedirects {

    private static final Object[] NONE = new Object[0];

    private static final ConcurrentHashMap<Object, State> STATES = new ConcurrentHashMap<>();

    /** Attributes whose redirect is being resolved on this thread: a nested lookup of one of them is not redirected again. */
    private static final ThreadLocal<ArrayList<Object>> ENTERED = ThreadLocal.withInitial(() -> new ArrayList<>(4));

    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** Sources by the target their mapping creates on entities that have only the source (see {@link #creatingSources}). */
    private static volatile CreatorIndex creators;

    private AttributeRedirects() {
    }

    /** What the current unifier does with one source attribute. */
    public static final class Decision {
        private final long version;
        private final AttributeMappingEntry mapping;
        private final Object target;
        private final boolean redirects;
        private final boolean forwards;
        private final boolean creates;
        private final String sourceId;

        private Decision(long version, AttributeMappingEntry mapping, Object target, boolean redirects, boolean forwards,
                         boolean creates, String sourceId) {
            this.version = version;
            this.mapping = mapping;
            this.target = target;
            this.redirects = redirects;
            this.forwards = forwards;
            this.creates = creates;
            this.sourceId = sourceId;
        }

        /** The mapping of the attribute, or null when it has none. */
        public AttributeMappingEntry mapping() {
            return mapping;
        }

        /** The first registered target attribute (null without a mapping or for onlyVisualChange). */
        @SuppressWarnings("unchecked")
        public <A> A target() {
            return (A) target;
        }

        /** Bidirectional mapping to another registered attribute: lookups of the source return the target instance. */
        public boolean redirects() {
            return redirects;
        }

        /**
         * fullReplacement mapping to another registered attribute: lookups of the source return its own (frozen)
         * instance, but modifiers added to it go to the target instance, converted (see {@link ModifierRedirect#forward}).
         */
        public boolean forwards() {
            return forwards;
        }

        /**
         * A mapping to another registered attribute that changes values (bidirectional, unidirectional or
         * fullReplacement, not onlyVisualChange): an entity that has the source but not the target gets a
         * target instance (see {@link #createdTargetBase}).
         */
        public boolean creates() {
            return creates;
        }

        public String sourceId() {
            return sourceId;
        }

        /** The unifier version this decision was made for. */
        public long version() {
            return version;
        }
    }

    /** The cached decision and the targets lookups of one attribute were redirected to in this session. */
    public static final class State {
        private final Object attribute;
        private volatile Decision decision;
        private volatile Object[] pastTargets = NONE;

        private State(Object attribute) {
            this.attribute = attribute;
        }

        public Decision decision() {
            long version = Attributifaction.getAttributeUnifierVersion(); // read before the unifier it was built from
            Decision d = decision;
            if (d == null || d.version != version) {
                d = compute(attribute, version);
                decision = d;
            }
            return d;
        }

        /** Targets lookups of this attribute were redirected to since the game started (any mapping version). */
        public Object[] pastTargets() {
            return pastTargets;
        }
    }

    public static State state(Object attribute) {
        State state = STATES.get(attribute);
        return state != null ? state : STATES.computeIfAbsent(attribute, State::new);
    }

    public static Decision decision(Object attribute) {
        return state(attribute).decision();
    }

    private static Decision compute(Object attribute, long version) {
        AttributeUnifier unifier = Attributifaction.getAttributeUnifier();
        if (unifier == null) return new Decision(version, null, null, false, false, false, null);
        String sourceId = idOf(attribute);
        AttributeMappingEntry mapping = sourceId != null ? unifier.getMapping(sourceId) : null;
        if (mapping == null) return new Decision(version, null, null, false, false, false, sourceId);
        Object target = mapping.isOnlyVisualChange() ? null : AttributeUtils.getFirstAvailableAttribute(mapping.getTargetAttributes());
        boolean redirects = target != null && target != attribute
            && !mapping.isFullReplacement() && !mapping.isUnidirectional();
        boolean forwards = target != null && target != attribute && mapping.isFullReplacement();
        boolean creates = target != null && target != attribute;
        return new Decision(version, mapping, target, redirects, forwards, creates, sourceId);
    }

    /** The registered attributes whose mapping creates {@code attribute} as their target, for the current unifier. */
    private static final class CreatorIndex {
        private final long version;
        private final int registered;
        private final HashMap<Object, Object[]> sources;

        private CreatorIndex(long version, int registered, HashMap<Object, Object[]> sources) {
            this.version = version;
            this.registered = registered;
            this.sources = sources;
        }
    }

    /**
     * The sources whose mapping {@link Decision#creates() creates} this attribute as their target (none when
     * it is no such target), ordered by attribute id: a target several sources map to takes its base from the
     * first of them the entity has. Rebuilt when the unifier changes or attributes are registered.
     */
    public static Object[] creatingSources(Object attribute) {
        long version = Attributifaction.getAttributeUnifierVersion(); // read before the unifier it is built from
        int registered = BuiltInRegistries.ATTRIBUTE.size();
        CreatorIndex index = creators;
        if (index == null || index.version != version || index.registered != registered) {
            index = buildCreators(version, registered);
            creators = index;
        }
        Object[] sources = index.sources.get(attribute);
        return sources != null ? sources : NONE;
    }

    private static CreatorIndex buildCreators(long version, int registered) {
        HashMap<Object, ArrayList<Object>> byTarget = new HashMap<>();
        if (Attributifaction.getAttributeUnifier() != null) {
            for (Object key : BuiltInRegistries.ATTRIBUTE.keySet()) {
                Object attribute = AttributeUtils.getAttributeByName(key.toString());
                if (attribute == null) continue;
                Decision d = decision(attribute);
                if (d.creates) byTarget.computeIfAbsent(d.target, t -> new ArrayList<>(2)).add(attribute);
            }
        }
        HashMap<Object, Object[]> sources = new HashMap<>();
        byTarget.forEach((target, list) -> {
            // A fixed order, so the source a created target takes its base from does not depend on lookups
            list.sort(Comparator.comparing(a -> String.valueOf(idOf(a))));
            sources.put(target, list.toArray());
        });
        return new CreatorIndex(version, registered, sources);
    }

    /**
     * Base value of a target created on an entity that has only the source, from the source's base, so that
     * reading the source (value and base, without modifiers) stays the same: bidirectional reads the target
     * back as (target - subtract) x equivalence, so the base is {@link #toTarget}; unidirectional reads the
     * target as it is, so the base is the source's; fullReplacement keeps the source working at its own base
     * (frozen), so the target keeps its own default base ({@code targetDefault}): otherwise the base would count twice.
     */
    public static double createdTargetBase(AttributeMappingEntry mapping, double sourceBase, double targetDefault) {
        if (mapping.isFullReplacement()) return targetDefault;
        return mapping.isUnidirectional() ? sourceBase : toTarget(mapping, sourceBase);
    }

    @SuppressWarnings("unchecked")
    private static String idOf(Object attribute) {
        //? if >=1.20.5 {
        return AttributeUtils.getAttributeId((Holder<Attribute>) attribute);
        //?} else {
        /*return AttributeUtils.getAttributeId((Attribute) attribute);
        *///?}
    }

    /** Remembers that a lookup of the state's attribute returned the instance of {@code target}. */
    public static void rememberTarget(State state, Object target) {
        if (contains(state.pastTargets, target)) return;
        synchronized (state) {
            Object[] past = state.pastTargets;
            if (contains(past, target)) return;
            Object[] grown = Arrays.copyOf(past, past.length + 1);
            grown[past.length] = target;
            state.pastTargets = grown;
        }
    }

    /**
     * Attributes whose existing instances also lose a modifier removed from the instance of {@code returned}
     * that a lookup of {@code source} gave back: the source's own instance and every earlier target, so a
     * modifier added under another mapping (before a /reload) is not left behind.
     */
    public static Object[] lookupPartners(State state, Object source, Object returned) {
        Object[] past = state.pastTargets;
        ArrayList<Object> partners = new ArrayList<>(past.length + 1);
        if (source != returned) partners.add(source);
        for (Object p : past) {
            if (p != returned && p != source && !partners.contains(p)) partners.add(p);
        }
        return partners.isEmpty() ? NONE : partners.toArray();
    }

    /** Attributes whose existing instances also lose modifiers removed directly from {@code source} (current and earlier targets). */
    public static Object[] removalPartners(State state, Object source) {
        Decision d = state.decision();
        Object[] past = state.pastTargets;
        boolean moves = d.redirects || d.forwards;
        if (!moves && past.length == 0) return NONE;
        ArrayList<Object> partners = new ArrayList<>(past.length + 1);
        if (moves) partners.add(d.target);
        for (Object p : past) {
            if (p != source && !partners.contains(p)) partners.add(p);
        }
        return partners.isEmpty() ? NONE : partners.toArray();
    }

    private static boolean contains(Object[] array, Object value) {
        for (Object o : array) {
            if (o == value) return true;
        }
        return false;
    }

    /** Value of the target in source units: (target - subtract) x equivalence, as AttributeMap.getValue(source) reports it. */
    public static double toSource(AttributeMappingEntry mapping, double targetValue) {
        return (targetValue - mapping.getSubtractValue()) * mapping.getEquivalence();
    }

    /** Inverse of {@link #toSource}: source / equivalence + subtract (unchanged when the equivalence is 0). */
    public static double toTarget(AttributeMappingEntry mapping, double sourceValue) {
        double equivalence = mapping.getEquivalence();
        return equivalence == 0.0 ? sourceValue : sourceValue / equivalence + mapping.getSubtractValue();
    }

    /** Marks the attribute as being resolved on this thread; false if it already is (the nested call runs vanilla). */
    public static boolean enter(Object attribute) {
        ArrayList<Object> entered = ENTERED.get();
        for (int i = 0, n = entered.size(); i < n; i++) {
            if (entered.get(i) == attribute) return false;
        }
        entered.add(attribute);
        return true;
    }

    public static void exit(Object attribute) {
        ArrayList<Object> entered = ENTERED.get();
        for (int i = entered.size() - 1; i >= 0; i--) {
            if (entered.get(i) == attribute) {
                entered.remove(i);
                return;
            }
        }
    }

    /** The runtime name of the innermost method of {@code owner} on this thread's stack, mixin handlers skipped. */
    public static String innermostMethodOf(Class<?> owner) {
        return WALKER.walk(frames -> frames
            .filter(f -> f.getDeclaringClass() == owner && f.getMethodName().indexOf('$') < 0)
            .map(StackWalker.StackFrame::getMethodName)
            .findFirst()
            .orElse(null));
    }

    /** Whether a method of {@code owner} with this runtime name is on this thread's stack. */
    public static boolean onStack(Class<?> owner, String method) {
        return WALKER.walk(frames -> frames.anyMatch(f -> f.getDeclaringClass() == owner && f.getMethodName().equals(method)));
    }
}