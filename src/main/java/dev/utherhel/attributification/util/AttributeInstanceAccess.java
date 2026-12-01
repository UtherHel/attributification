package dev.utherhel.attributification.util;

import net.minecraft.world.entity.ai.attributes.AttributeModifier;

/** Implemented by the attribute instance mixin. */
public interface AttributeInstanceAccess {

    /** Whether the instance holds this modifier as a permanent (saved) one. */
    boolean attributification$isPermanent(AttributeModifier modifier);
}
