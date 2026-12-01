package dev.utherhel.attributification.mixin;

//? if >=1.20.5 {
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeUtils;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.ai.attributes.Attribute;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * OPTIMIZED: Changes translation key for all mappings
 * Uses AttributeUtils for shared caching
 * Source attribute always shows target's name
 * <p>
 * Collision warning: this replaces {@code Attribute.getDescriptionId()} globally, not only in item tooltips.
 * Every caller sees the target's key for a source attribute — commands, the attribute screens and configs of
 * other mods, anything that uses the description id as a lookup or sort key. Several sources mapped to the
 * same target (wildcards, many-to-one merges) therefore share one name and cannot be told apart by it, and a
 * mod that keys data by the description id gets the target's entry for a source. Use the registry id
 * ({@link AttributeUtils#getAttributeIdDirect}) to identify an attribute. Kept as is on purpose: the source
 * must read as its target wherever the player sees it.
 */
@Mixin(Attribute.class)
public class AttributeMixin {
    
    @Unique
    private static final ThreadLocal<Boolean> isProcessing = ThreadLocal.withInitial(() -> false);
    
    /**
     * Changes translation key: source → target name
     */
    @Inject(method = "getDescriptionId", at = @At("HEAD"), cancellable = true)
    private void changeTranslationKey(CallbackInfoReturnable<String> cir) {
        if (Boolean.TRUE.equals(isProcessing.get())) return;
        
        isProcessing.set(true);
        try {
            AttributeUnifier unifier = Attributifaction.getAttributeUnifier();
            if (unifier == null) return;
            
            Attribute self = (Attribute) (Object) this;
            String sourceId = AttributeUtils.getAttributeIdDirect(self);
            
            if (sourceId == null || !unifier.shouldUnify(sourceId)) return;
            
            AttributeMappingEntry mapping = unifier.getMapping(sourceId);
            if (mapping == null) return;
            
            // Get target attribute using AttributeUtils
            Holder<Attribute> targetEntry = AttributeUtils.getFirstAvailableAttribute(mapping.getTargetAttributes());
            if (targetEntry == null) return;
            
            Attribute target = AttributeUtils.getValue(targetEntry);
            if (target == null || target == self) return;
            
            // Return target's translation key
            cir.setReturnValue(target.getDescriptionId());
        } finally {
            isProcessing.remove();
        }
    }
}
//?} else {
/*import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeUtils;
import net.minecraft.world.entity.ai.attributes.Attribute;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * OPTIMIZED: Changes translation key for all mappings
 * Uses AttributeUtils for shared caching
 * Source attribute always shows target's name
 * <p>
 * Collision warning: this replaces {@code Attribute.getDescriptionId()} globally, not only in item tooltips.
 * Every caller sees the target's key for a source attribute — commands, the attribute screens and configs of
 * other mods, anything that uses the description id as a lookup or sort key. Several sources mapped to the
 * same target (wildcards, many-to-one merges) therefore share one name and cannot be told apart by it, and a
 * mod that keys data by the description id gets the target's entry for a source. Use the registry id
 * ({@link AttributeUtils#getAttributeId}) to identify an attribute. Kept as is on purpose: the source
 * must read as its target wherever the player sees it.
 ^/
@Mixin(Attribute.class)
public class AttributeMixin {
    
    @Unique
    private static final ThreadLocal<Boolean> isProcessing = ThreadLocal.withInitial(() -> false);
    
    /^*
     * Changes translation key: source → target name
     ^/
    @Inject(method = "getDescriptionId", at = @At("RETURN"), cancellable = true)
    private void changeTranslationKey(CallbackInfoReturnable<String> cir) {
        Boolean processing = isProcessing.get();
        if (Boolean.TRUE.equals(processing)) return;
        
        isProcessing.set(true);
        try {
            AttributeUnifier unifier = Attributifaction.getAttributeUnifier();
            if (unifier == null) return;
            
            Attribute self = (Attribute) (Object) this;
            String sourceId = AttributeUtils.getAttributeId(self);
            
            if (sourceId == null || !unifier.shouldUnify(sourceId)) return;
            
            AttributeMappingEntry mapping = unifier.getMapping(sourceId);
            if (mapping == null) return;
            
            // Get target attribute using AttributeUtils
            Attribute target = AttributeUtils.getFirstAvailableAttribute(mapping.getTargetAttributes());
            if (target == null || target == self) return;
            
            // Return target's translation key
            cir.setReturnValue(target.getDescriptionId());
        } finally {
            isProcessing.set(false);
        }
    }
}
*///?}
