package dev.utherhel.attributification.mixin;

//? if >=1.20.5 {
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeInstanceAccess;
import dev.utherhel.attributification.util.AttributeRedirects;
import dev.utherhel.attributification.util.AttributeUtils;
import dev.utherhel.attributification.util.ModifierRedirect;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Applies a source lookup to the (target) instance it returned: converts added modifiers and the base value,
 * reports values in source units, and forwards removals to the partner instances. See {@link ModifierRedirect}.
 */
@Mixin(AttributeInstance.class)
public abstract class EntityAttributeInstanceMixin implements AttributeInstanceAccess {

    /** Above zero inside calculateValue, whose own getBaseValue() call must stay in target units. */
    @Unique
    private int attributification$calculating;

    @Shadow
    @Final
    private Map<?, AttributeModifier> permanentModifiers;

    @Override
    public boolean attributification$isPermanent(AttributeModifier modifier) {
        return permanentModifiers.containsKey(modifier.id());
    }

    /**
     * Convert modifier when added: every public add method, so the stored and the permanent (saved) copy
     * are both the converted one. addModifier (private) is not hooked, so nothing is converted twice.
     */
    @ModifyVariable(method = {"addTransientModifier", "addPermanentModifier", "addOrUpdateTransientModifier"}, at = @At("HEAD"), argsOnly = true)
    private AttributeModifier convertAddedModifier(AttributeModifier modifier) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return modifier;
        AttributeModifier converted = convert(modifier, pending.mapping());
        return converted != null ? converted : modifier;
    }

    //? if >=1.21 {
    @ModifyVariable(method = "addOrReplacePermanentModifier", at = @At("HEAD"), argsOnly = true)
    private AttributeModifier convertReplacedModifier(AttributeModifier modifier) {
        return convertAddedModifier(modifier);
    }
    //?}

    /**
     * fullReplacement: a modifier added to the source's own instance through a source lookup goes, converted,
     * to the target instance instead, so the source stays at its base and the bonus is not lost. A modifier the
     * target already holds under that id is replaced (the source's own checks cannot see it there).
     */
    @Inject(method = {"addTransientModifier", "addOrUpdateTransientModifier"}, at = @At("HEAD"), cancellable = true)
    private void forwardTransientModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (attributification$forward(modifier, false)) ci.cancel();
    }

    @Inject(method = "addPermanentModifier", at = @At("HEAD"), cancellable = true)
    private void forwardPermanentModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (attributification$forward(modifier, true)) ci.cancel();
    }

    //? if >=1.21 {
    @Inject(method = "addOrReplacePermanentModifier", at = @At("HEAD"), cancellable = true)
    private void forwardReplacedModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (attributification$forward(modifier, true)) ci.cancel();
    }
    //?}

    @Unique
    private boolean attributification$forward(AttributeModifier modifier, boolean permanent) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null) return false;
        AttributeInstance target = pending.forwardTarget();
        if (target == null) return false;
        AttributeModifier converted = AttributeUtils.convertModifier(modifier, pending.forwardMapping());
        pending.keepAcross(() -> {
            AttributeModifier existing = target.getModifier(converted.id());
            if (existing != null) target.removeModifier(existing);
            if (permanent) {
                target.addPermanentModifier(converted);
            } else {
                target.addTransientModifier(converted);
            }
        });
        if (AttributificationLogger.isInfoEnabled()) {
            AttributificationLogger.info("[EntityAttributeInstance] Full replacement: moved modifier " + modifier.id() + " to the target, "
                + modifier.amount() + " -> " + converted.amount());
        }
        return true;
    }

    /**
     * fullReplacement: modifiers added through a source lookup sit on the target, so reads of a modifier through
     * that lookup also find it there (a mod that checks before adding does not add it again).
     */
    @Inject(method = "getModifier", at = @At("RETURN"), cancellable = true)
    //? if >=1.21 {
    private void forwardedModifier(ResourceLocation id, CallbackInfoReturnable<AttributeModifier> cir) {
    //?} else {
    /*private void forwardedModifier(UUID id, CallbackInfoReturnable<AttributeModifier> cir) {
    *///?}
        if (cir.getReturnValue() != null) return;
        ModifierRedirect pending = ModifierRedirect.peek((AttributeInstance) (Object) this);
        AttributeInstance target = pending != null ? pending.forwardTarget() : null;
        if (target == null) return;
        AttributeModifier[] found = new AttributeModifier[1];
        pending.keepAcross(() -> found[0] = target.getModifier(id));
        if (found[0] != null) cir.setReturnValue(found[0]);
    }

    //? if >=1.21 {
    @Inject(method = "hasModifier", at = @At("RETURN"), cancellable = true)
    private void hasForwardedModifier(ResourceLocation id, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) return;
        ModifierRedirect pending = ModifierRedirect.peek((AttributeInstance) (Object) this);
        AttributeInstance target = pending != null ? pending.forwardTarget() : null;
        if (target == null) return;
        boolean[] found = new boolean[1];
        pending.keepAcross(() -> found[0] = target.hasModifier(id));
        if (found[0]) cir.setReturnValue(true);
    }
    //?}

    /**
     * setBaseValue through a source lookup is in source units: base_target = base_source / equivalence + subtract
     */
    @ModifyVariable(method = "setBaseValue", at = @At("HEAD"), argsOnly = true)
    private double convertBaseValue(double value) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return value;
        return AttributeRedirects.toTarget(pending.mapping(), value);
    }

    /**
     * getBaseValue through a source lookup reports source units, as AttributeMap.getBaseValue(source) does
     */
    @Inject(method = "getBaseValue", at = @At("RETURN"), cancellable = true)
    private void baseValueInSourceUnits(CallbackInfoReturnable<Double> cir) {
        if (attributification$calculating > 0) return;
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return;
        cir.setReturnValue(AttributeRedirects.toSource(pending.mapping(), cir.getReturnValueD()));
    }

    /**
     * getValue through a source lookup reports source units, as AttributeMap.getValue(source) does
     */
    @Inject(method = "getValue", at = @At("RETURN"), cancellable = true)
    private void valueInSourceUnits(CallbackInfoReturnable<Double> cir) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return;
        cir.setReturnValue(AttributeRedirects.toSource(pending.mapping(), cir.getReturnValueD()));
    }

    /**
     * Saving, loading or copying this instance is not an operation of the source lookup: a pending redirect
     * is dropped, so the saved base value and modifiers stay in target units.
     */
    //? if >=1.21.6 {
    /*@Inject(method = "pack", at = @At("HEAD"))
    *///?} else {
    @Inject(method = "save", at = @At("HEAD"))
    //?}
    private void clearPendingBeforeSave(CallbackInfoReturnable<?> cir) {
        ModifierRedirect.clear();
    }

    //? if >=1.21.6 {
    /*@Inject(method = {"apply", "replaceFrom"}, at = @At("HEAD"), require = 2)
    *///?} else {
    @Inject(method = {"load", "replaceFrom"}, at = @At("HEAD"), require = 2)
    //?}
    private void clearPendingBeforeLoad(CallbackInfo ci) {
        ModifierRedirect.clear();
    }

    @Inject(method = "calculateValue", at = @At("HEAD"))
    private void enterCalculation(CallbackInfoReturnable<Double> cir) {
        attributification$calculating++;
    }

    @Inject(method = "calculateValue", at = @At("RETURN"))
    private void exitCalculation(CallbackInfoReturnable<Double> cir) {
        if (attributification$calculating > 0) attributification$calculating--;
    }

    /**
     * A modifier removed through a source lookup is also removed from the source's own instance and from
     * earlier targets, so a /reload that changed the mapping leaves no orphans.
     */
    @Inject(method = "removeModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V", at = @At("HEAD"))
    private void removeFromPartners(AttributeModifier modifier, CallbackInfo ci) {
        removeIdFromPartners(modifier.id());
    }

    //? if >=1.21 {
    @Inject(method = "removeModifier(Lnet/minecraft/resources/ResourceLocation;)Z", at = @At("HEAD"))
    private void removeFromPartnersById(ResourceLocation id, CallbackInfoReturnable<Boolean> cir) {
        removeIdFromPartners(id);
    }
    //?} else {
    /*@Inject(method = "removeModifier(Ljava/util/UUID;)V", at = @At("HEAD"))
    private void removeFromPartnersById(UUID id, CallbackInfo ci) {
        removeIdFromPartners(id);
    }

    @Inject(method = "removePermanentModifier", at = @At("HEAD"))
    private void removePermanentFromPartners(UUID id, CallbackInfoReturnable<Boolean> cir) {
        removeIdFromPartners(id);
    }
    *///?}

    @Unique
    private void removeIdFromPartners(Object id) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending != null) pending.removeFromPartners(id);
    }

    /**
     * Converts a modifier that reached this (target) instance through a source attribute lookup.
     * Item modifiers are converted when the item's modifiers are built and the target mod's own
     * modifiers are already in target units, so neither is converted here. Only bidirectional
     * mappings redirect lookups, so the mapping is never onlyVisualChange or fullReplacement.
     */
    @Unique
    private static AttributeModifier convert(AttributeModifier modifier, AttributeMappingEntry mapping) {
        // Convert value and operation
        AttributeModifier.Operation op = modifier.operation();
        double value = modifier.amount();
        boolean changed = false;

        // Convert value (only for ADDITION)
        if (op == AttributeModifier.Operation.ADD_VALUE) {
            double newValue = value / mapping.getConversionEquivalence();
            if (newValue != value) {
                value = newValue;
                changed = true;
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[EntityAttributeInstance] Converted value: " +
                        modifier.amount() + " -> " + value + " (÷" + mapping.getConversionEquivalence() + ")");
                }
            }
        }

        // Convert operation
        if (op == AttributeModifier.Operation.ADD_VALUE) {
            switch (mapping.getOperationConversionType()) {
                case ADDITION_TO_MULTIPLY_BASE:
                    op = AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
                    changed = true;
                    AttributificationLogger.info("[EntityAttributeInstance] Converted operation: ADD_VALUE -> ADD_MULTIPLIED_BASE");
                    break;
                case ADDITION_TO_MULTIPLY_TOTAL:
                    op = AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
                    changed = true;
                    AttributificationLogger.info("[EntityAttributeInstance] Converted operation: ADD_VALUE -> ADD_MULTIPLIED_TOTAL");
                    break;
                case DEFAULT:
                default:
                    // No conversion
                    break;
            }
        }

        if (!changed) return null;

        return new AttributeModifier(
            modifier.id(),
            //? if <1.21 {
            /*modifier.name(),
            *///?}
            value,
            op
        );
    }
}
//?} else {
/*import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeInstanceAccess;
import dev.utherhel.attributification.util.AttributeRedirects;
import dev.utherhel.attributification.util.AttributeUtils;
import dev.utherhel.attributification.util.ModifierRedirect;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * Applies a source lookup to the (target) instance it returned: converts added modifiers and the base value,
 * reports values in source units, and forwards removals to the partner instances. See {@link ModifierRedirect}.
 ^/
@Mixin(AttributeInstance.class)
public abstract class EntityAttributeInstanceMixin implements AttributeInstanceAccess {

    /^* Above zero inside calculateValue, whose own getBaseValue() call must stay in target units. ^/
    @Unique
    private int attributification$calculating;

    @Shadow
    @Final
    private Set<AttributeModifier> permanentModifiers;

    @Override
    public boolean attributification$isPermanent(AttributeModifier modifier) {
        return permanentModifiers.contains(modifier);
    }

    /^*
     * Convert modifier when added (temporary or persistent), so the stored and the permanent (saved) copy
     * are both the converted one. addModifier (private) is not hooked, so nothing is converted twice.
     ^/
    @ModifyVariable(method = {"addTransientModifier", "addPermanentModifier"}, at = @At("HEAD"), argsOnly = true)
    private AttributeModifier convertAddedModifier(AttributeModifier modifier) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return modifier;
        AttributeModifier converted = convert(modifier, pending.mapping());
        return converted != null ? converted : modifier;
    }

    /^*
     * fullReplacement: a modifier added to the source's own instance through a source lookup goes, converted,
     * to the target instance instead, so the source stays at its base and the bonus is not lost. A modifier the
     * target already holds under that id is replaced (the source's own checks cannot see it there).
     ^/
    @Inject(method = "addTransientModifier", at = @At("HEAD"), cancellable = true)
    private void forwardTransientModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (attributification$forward(modifier, false)) ci.cancel();
    }

    @Inject(method = "addPermanentModifier", at = @At("HEAD"), cancellable = true)
    private void forwardPermanentModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (attributification$forward(modifier, true)) ci.cancel();
    }

    @Unique
    private boolean attributification$forward(AttributeModifier modifier, boolean permanent) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null) return false;
        AttributeInstance target = pending.forwardTarget();
        if (target == null) return false;
        AttributeModifier converted = AttributeUtils.convertModifier(modifier, pending.forwardMapping());
        pending.keepAcross(() -> {
            AttributeModifier existing = target.getModifier(converted.getId());
            if (existing != null) target.removeModifier(existing.getId());
            if (permanent) {
                target.addPermanentModifier(converted);
            } else {
                target.addTransientModifier(converted);
            }
        });
        if (AttributificationLogger.isInfoEnabled()) {
            AttributificationLogger.info("[EntityAttributeInstance] Full replacement: moved modifier " + modifier.getId() + " to the target, "
                + modifier.getAmount() + " -> " + converted.getAmount());
        }
        return true;
    }

    /^*
     * fullReplacement: modifiers added through a source lookup sit on the target, so reads of a modifier through
     * that lookup also find it there (a mod that checks before adding does not add it again).
     ^/
    @Inject(method = "getModifier", at = @At("RETURN"), cancellable = true)
    private void forwardedModifier(UUID id, CallbackInfoReturnable<AttributeModifier> cir) {
        if (cir.getReturnValue() != null) return;
        ModifierRedirect pending = ModifierRedirect.peek((AttributeInstance) (Object) this);
        AttributeInstance target = pending != null ? pending.forwardTarget() : null;
        if (target == null) return;
        AttributeModifier[] found = new AttributeModifier[1];
        pending.keepAcross(() -> found[0] = target.getModifier(id));
        if (found[0] != null) cir.setReturnValue(found[0]);
    }

    /^*
     * setBaseValue through a source lookup is in source units: base_target = base_source / equivalence + subtract
     ^/
    @ModifyVariable(method = "setBaseValue", at = @At("HEAD"), argsOnly = true)
    private double convertBaseValue(double value) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return value;
        return AttributeRedirects.toTarget(pending.mapping(), value);
    }

    /^*
     * getBaseValue through a source lookup reports source units, as AttributeMap.getBaseValue(source) does
     ^/
    @Inject(method = "getBaseValue", at = @At("RETURN"), cancellable = true)
    private void baseValueInSourceUnits(CallbackInfoReturnable<Double> cir) {
        if (attributification$calculating > 0) return;
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return;
        cir.setReturnValue(AttributeRedirects.toSource(pending.mapping(), cir.getReturnValueD()));
    }

    /^*
     * getValue through a source lookup reports source units, as AttributeMap.getValue(source) does
     ^/
    @Inject(method = "getValue", at = @At("RETURN"), cancellable = true)
    private void valueInSourceUnits(CallbackInfoReturnable<Double> cir) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending == null || pending.mapping() == null) return;
        cir.setReturnValue(AttributeRedirects.toSource(pending.mapping(), cir.getReturnValueD()));
    }

    /^*
     * Saving, loading or copying this instance is not an operation of the source lookup: a pending redirect
     * is dropped, so the saved base value and modifiers stay in target units.
     ^/
    @Inject(method = "save", at = @At("HEAD"))
    private void clearPendingBeforeSave(CallbackInfoReturnable<?> cir) {
        ModifierRedirect.clear();
    }

    @Inject(method = {"load", "replaceFrom"}, at = @At("HEAD"), require = 2)
    private void clearPendingBeforeLoad(CallbackInfo ci) {
        ModifierRedirect.clear();
    }

    @Inject(method = "calculateValue", at = @At("HEAD"))
    private void enterCalculation(CallbackInfoReturnable<Double> cir) {
        attributification$calculating++;
    }

    @Inject(method = "calculateValue", at = @At("RETURN"))
    private void exitCalculation(CallbackInfoReturnable<Double> cir) {
        if (attributification$calculating > 0) attributification$calculating--;
    }

    /^*
     * A modifier removed through a source lookup is also removed from the source's own instance and from
     * earlier targets, so a /reload that changed the mapping leaves no orphans.
     ^/
    @Inject(method = "removeModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V", at = @At("HEAD"))
    private void removeFromPartners(AttributeModifier modifier, CallbackInfo ci) {
        removeIdFromPartners(modifier.getId());
    }

    @Inject(method = "removeModifier(Ljava/util/UUID;)V", at = @At("HEAD"))
    private void removeFromPartnersById(UUID id, CallbackInfo ci) {
        removeIdFromPartners(id);
    }

    @Inject(method = "removePermanentModifier", at = @At("HEAD"))
    private void removePermanentFromPartners(UUID id, CallbackInfoReturnable<Boolean> cir) {
        removeIdFromPartners(id);
    }

    @Unique
    private void removeIdFromPartners(Object id) {
        ModifierRedirect pending = ModifierRedirect.lookup((AttributeInstance) (Object) this);
        if (pending != null) pending.removeFromPartners(id);
    }

    /^*
     * Converts a modifier that reached this (target) instance through a source attribute lookup.
     * Item modifiers are converted when the item's modifiers are built and the target mod's own
     * modifiers are already in target units, so neither is converted here. Only bidirectional
     * mappings redirect lookups, so the mapping is never onlyVisualChange or fullReplacement.
     ^/
    @Unique
    private static AttributeModifier convert(AttributeModifier modifier, AttributeMappingEntry mapping) {
        // Convert value and operation
        AttributeModifier.Operation op = modifier.getOperation();
        double value = modifier.getAmount();
        boolean changed = false;

        // Convert value (only for ADDITION)
        if (op == AttributeModifier.Operation.ADDITION) {
            double newValue = value / mapping.getConversionEquivalence();
            if (newValue != value) {
                value = newValue;
                changed = true;
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[EntityAttributeInstance] Converted value: " +
                        modifier.getAmount() + " -> " + value + " (÷" + mapping.getConversionEquivalence() + ")");
                }
            }
        }

        // Convert operation
        if (op == AttributeModifier.Operation.ADDITION) {
            switch (mapping.getOperationConversionType()) {
                case ADDITION_TO_MULTIPLY_BASE:
                    op = AttributeModifier.Operation.MULTIPLY_BASE;
                    changed = true;
                    AttributificationLogger.info("[EntityAttributeInstance] Converted operation: ADDITION -> MULTIPLY_BASE");
                    break;
                case ADDITION_TO_MULTIPLY_TOTAL:
                    op = AttributeModifier.Operation.MULTIPLY_TOTAL;
                    changed = true;
                    AttributificationLogger.info("[EntityAttributeInstance] Converted operation: ADDITION -> MULTIPLY_TOTAL");
                    break;
                case DEFAULT:
                default:
                    // No conversion
                    break;
            }
        }

        if (!changed) return null;

        return new AttributeModifier(
            modifier.getId(),
            //? if >=1.20.3 {
            modifier.save().getString("Name"),
            //?} else {
            /^modifier.getName(),
            ^///?}
            value,
            op
        );
    }
}
*///?}
