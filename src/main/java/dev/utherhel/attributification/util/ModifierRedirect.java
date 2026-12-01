package dev.utherhel.attributification.util;

import dev.utherhel.attributification.config.AttributeMappingEntry;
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
 * or an operation on another instance in the same thread drops it, and nothing is kept between lookups.
 * Modifiers added to the target any other way (item modifiers that were already converted, the target mod's
 * own modifiers) are left alone.
 */
public final class ModifierRedirect {

    /** Threads that hold a redirect: while 0, the hot paths skip the thread-local entirely. */
    private static final AtomicInteger ACTIVE = new AtomicInteger();

    private static final ThreadLocal<ModifierRedirect> PENDING = ThreadLocal.withInitial(ModifierRedirect::new);

    private static final Object[] NO_PARTNERS = new Object[0];

    private AttributeInstance target;
    private AttributeMap map;
    private AttributeMappingEntry mapping;
    private Object[] partners = NO_PARTNERS;

    private ModifierRedirect() {
    }

    /**
     * @param target   the instance the lookup returned
     * @param map      the map it belongs to
     * @param mapping  the mapping to convert with, or null to only forward removals
     * @param partners attributes whose existing instances also lose removed modifier ids
     */
    public static void set(AttributeInstance target, AttributeMap map, AttributeMappingEntry mapping, Object[] partners) {
        ModifierRedirect pending = PENDING.get();
        if (pending.target == null) ACTIVE.incrementAndGet();
        pending.target = target;
        pending.map = map;
        pending.mapping = mapping;
        pending.partners = partners != null ? partners : NO_PARTNERS;
    }

    public static void clear() {
        if (ACTIVE.get() == 0) return;
        PENDING.get().reset();
    }

    private void reset() {
        if (target == null) return;
        target = null;
        map = null;
        mapping = null;
        partners = NO_PARTNERS;
        ACTIVE.decrementAndGet();
    }

    /** The pending redirect if it returned {@code instance}; a redirect for another instance is dropped. */
    public static ModifierRedirect lookup(AttributeInstance instance) {
        if (ACTIVE.get() == 0) return null;
        ModifierRedirect pending = PENDING.get();
        if (pending.target == null) return null;
        if (pending.target != instance) {
            pending.reset();
            return null;
        }
        return pending;
    }

    /** The mapping to convert with, or null when the lookup was not redirected. */
    public AttributeMappingEntry mapping() {
        return mapping;
    }

    /** Removes the modifier id from the partner instances; the redirect stays for the next operations. */
    public void removeFromPartners(Object modifierId) {
        if (partners.length == 0 || map == null) return;
        AttributeInstance instance = target;
        AttributeMap owner = map;
        AttributeMappingEntry mappingNow = mapping;
        Object[] partnersNow = partners;
        ((AttributeMapAccess) (Object) owner).attributification$removeModifierFrom(partnersNow, modifierId, instance);
        set(instance, owner, mappingNow, partnersNow); // the removals touched other instances and dropped it
    }
}
