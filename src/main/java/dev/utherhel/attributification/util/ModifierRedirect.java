package dev.utherhel.attributification.util;

import dev.utherhel.attributification.config.AttributeMappingEntry;
import java.lang.ref.Cleaner;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;

/**
 * Remembers, per thread, the instance that the last lookup of a mapped attribute returned
 * ({@code getInstance(source)} redirected to the target, or the source's own instance when it was redirected
 * before). The operations that follow on that instance came from the source: added modifiers and base values
 * are converted with the mapping, read values are converted back, and removed modifier ids are also removed
 * from the partner instances.
 * <p>
 * The redirect lasts only for the operations on that instance right after the lookup: any attribute map call
 * (lookups, collecting instances to sync or save, loading), saving / loading / copying an instance, or an
 * operation on another instance in the same thread drops it, and nothing is kept between lookups.
 * Modifiers added to the target any other way (item modifiers that were already converted, the target mod's
 * own modifiers) are left alone.
 * <p>
 * A fullReplacement lookup returns the source's own instance (its value and base stay its own) with a
 * <em>forward</em>: modifiers added to it go, converted, to the target instance instead, and removed ids are
 * removed from the target too (it is one of the partners).
 * <p>
 * The instance and its map are held weakly, so a redirect left on a thread that stopped touching attributes
 * keeps no entity alive, and a thread that ends while holding one gives its {@link #ACTIVE} count back.
 */
public final class ModifierRedirect {

    /** Redirects held by all threads: while 0, the hot paths skip the thread-local entirely. */
    private static final AtomicInteger ACTIVE = new AtomicInteger();

    /** Gives the count back for the redirect of a thread that ended while holding it. */
    private static final Cleaner CLEANER = Cleaner.create();

    private static final ThreadLocal<ModifierRedirect> PENDING = ThreadLocal.withInitial(ModifierRedirect::new);

    private static final Object[] NO_PARTNERS = new Object[0];

    private final Held held = new Held();
    private WeakReference<AttributeInstance> target;
    private WeakReference<AttributeMap> map;
    private AttributeMappingEntry mapping;
    private Object[] partners = NO_PARTNERS;
    private WeakReference<AttributeInstance> forwardTo;
    /** The mapping of a forward; null when the redirect does not forward (see {@link #forward}). */
    private AttributeMappingEntry forwardMapping;

    private ModifierRedirect() {
        CLEANER.register(this, held);
    }

    /**
     * @param target   the instance the lookup returned
     * @param map      the map it belongs to
     * @param mapping  the mapping to convert with, or null to only forward removals
     * @param partners attributes whose existing instances also lose removed modifier ids
     */
    public static void set(AttributeInstance target, AttributeMap map, AttributeMappingEntry mapping, Object[] partners) {
        ModifierRedirect pending = PENDING.get();
        if (!pending.held.active) {
            pending.held.active = true;
            ACTIVE.incrementAndGet();
        }
        // Lookups mostly repeat the same instance: keep its reference instead of allocating a new one
        if (pending.target == null || pending.target.get() != target) pending.target = new WeakReference<>(target);
        if (pending.map == null || pending.map.get() != map) pending.map = new WeakReference<>(map);
        pending.mapping = mapping;
        pending.partners = partners != null ? partners : NO_PARTNERS;
        pending.forwardMapping = null;
    }

    /**
     * A fullReplacement lookup: {@code own} (the source's instance) was returned, modifiers added to it go to
     * {@code target} converted with {@code mapping}.
     *
     * @param partners attributes whose existing instances also lose removed modifier ids (the target among them)
     */
    public static void forward(AttributeInstance own, AttributeMap map, Object[] partners, AttributeInstance target,
                               AttributeMappingEntry mapping) {
        set(own, map, null, partners);
        ModifierRedirect pending = PENDING.get();
        if (pending.forwardTo == null || pending.forwardTo.get() != target) pending.forwardTo = new WeakReference<>(target);
        pending.forwardMapping = mapping;
    }

    public static void clear() {
        if (ACTIVE.get() == 0) return;
        PENDING.get().reset();
    }

    private void reset() {
        if (!held.active) return;
        held.active = false;
        mapping = null;
        partners = NO_PARTNERS;
        forwardMapping = null;
        ACTIVE.decrementAndGet();
    }

    /** The pending redirect if it returned {@code instance}; a redirect for another instance is dropped. */
    public static ModifierRedirect lookup(AttributeInstance instance) {
        if (ACTIVE.get() == 0) return null;
        ModifierRedirect pending = PENDING.get();
        if (!pending.held.active) return null;
        if (pending.target.get() != instance) {
            pending.reset();
            return null;
        }
        return pending;
    }

    /** The pending redirect if it returned {@code instance}, else null; unlike {@link #lookup} it drops nothing (for reads). */
    public static ModifierRedirect peek(AttributeInstance instance) {
        if (ACTIVE.get() == 0) return null;
        ModifierRedirect pending = PENDING.get();
        return pending.held.active && pending.target.get() == instance ? pending : null;
    }

    /** The mapping to convert with, or null when the lookup was not redirected. */
    public AttributeMappingEntry mapping() {
        return mapping;
    }

    /** The instance a fullReplacement lookup forwards added modifiers to, or null when it does not forward. */
    public AttributeInstance forwardTarget() {
        return forwardMapping != null ? forwardTo.get() : null;
    }

    /** The mapping to convert forwarded modifiers with (null when the redirect does not forward). */
    public AttributeMappingEntry forwardMapping() {
        return forwardMapping;
    }

    /** Removes the modifier id from the partner instances; the redirect stays for the next operations. */
    public void removeFromPartners(Object modifierId) {
        AttributeMap owner = map.get();
        AttributeInstance instance = target.get();
        if (partners.length == 0 || owner == null || instance == null) return;
        Object[] partnersNow = partners;
        keepAcross(() -> ((AttributeMapAccess) (Object) owner).attributification$removeModifierFrom(partnersNow, modifierId, instance));
    }

    /**
     * Runs an operation that touches other instances (which drops the redirect), then restores the redirect,
     * so the operations that follow on the looked-up instance still belong to the source lookup.
     */
    public void keepAcross(Runnable operation) {
        AttributeMap owner = map.get();
        AttributeInstance instance = target.get();
        AttributeMappingEntry mappingNow = mapping;
        Object[] partnersNow = partners;
        AttributeMappingEntry forwardMappingNow = forwardMapping;
        AttributeInstance forwardNow = forwardTarget();
        try {
            operation.run();
        } finally {
            if (owner != null && instance != null) {
                if (forwardNow != null) {
                    forward(instance, owner, partnersNow, forwardNow, forwardMappingNow);
                } else {
                    set(instance, owner, mappingNow, partnersNow);
                }
            }
        }
    }

    /** Whether the thread's redirect is held; the cleaner reads it once that redirect became unreachable. */
    private static final class Held implements Runnable {
        private volatile boolean active;

        @Override
        public void run() {
            if (active) {
                active = false;
                ACTIVE.decrementAndGet();
            }
        }
    }
}
