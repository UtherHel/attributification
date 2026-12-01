package dev.utherhel.attributification.util;

import net.minecraft.world.entity.ai.attributes.AttributeInstance;

/** Implemented by the attribute map mixin: access to the map's existing instances without creating or redirecting them. */
public interface AttributeMapAccess {

    /**
     * Removes the modifier with this id from the instances of these attributes that already exist in the map,
     * skipping {@code except}. The id is a ResourceLocation/Identifier (1.21+) or a UUID (older).
     */
    void attributification$removeModifierFrom(Object[] attributes, Object modifierId, AttributeInstance except);

    /**
     * Suspends the redirects while the map loads or copies attributes; every call is paired with
     * {@link #attributification$resume()}.
     *
     * @param method the runtime name of the suspending AttributeMap method when the resume is a RETURN hook
     *               that an exception can skip (the suspension then ends once that method left the stack),
     *               or null when the resume runs in a finally block
     */
    void attributification$suspend(String method);

    void attributification$resume();

    /**
     * Called before the map loads saved attributes (not copies): from then on it notes which attributes the
     * load looks up, so {@link #attributification$afterLoad()} knows which saved records it read.
     */
    void attributification$beforeLoad();

    /**
     * Called after a successful load: the saved record of a source whose target this map created (the target is
     * not in its supplier) went to the source's own instance; it moves to the target, converted (base by the
     * mapping's mode when the target had no record of its own, modifiers with their permanence).
     */
    void attributification$afterLoad();
}
