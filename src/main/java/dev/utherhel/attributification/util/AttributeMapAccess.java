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
}
