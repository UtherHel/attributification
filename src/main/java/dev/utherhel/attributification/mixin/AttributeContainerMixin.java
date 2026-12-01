package dev.utherhel.attributification.mixin;

//? if >=1.20.5 {
import com.google.common.collect.Multimap;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeInstanceAccess;
import dev.utherhel.attributification.util.AttributeMapAccess;
import dev.utherhel.attributification.util.AttributeRedirects;
import dev.utherhel.attributification.util.AttributeUtils;
import dev.utherhel.attributification.util.ModifierRedirect;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Redirects source → target. Decisions are cached per attribute in {@link AttributeRedirects}.
 */
@Mixin(AttributeMap.class)
public class AttributeContainerMixin implements AttributeMapAccess {

    @Shadow
    @Final
    private Map<Holder<Attribute>, AttributeInstance> attributes;

    @Shadow
    @Final
    private AttributeSupplier supplier;

    @Shadow
    private void onAttributeModified(AttributeInstance instance) {
        throw new AssertionError();
    }

    /**
     * Attributes this map already checked for a target to create ({@link #attributification$ensureTarget}),
     * for the unifier version in {@link #attributification$ensuredVersion}; null until a mapping that creates a
     * target is involved, so most maps never allocate it.
     */
    @Unique
    private HashSet<Object> attributification$ensured;

    @Unique
    private long attributification$ensuredVersion;

    /**
     * Above zero while this map creates a target or moves a source's record to it: the changes reported then
     * (the created target, the source's moved modifiers) are queued instead of joining the sets of changed
     * instances, which a caller may be walking at that moment (LivingEntity#refreshDirtyAttributes reads values
     * while it walks them, and a read may create a target). They join at the next read of those sets
     * ({@link #clearPendingBeforeRead}). A map is used on its entity's thread, so a plain counter is enough.
     */
    @Unique
    private int attributification$creating;

    @Unique
    private ArrayList<AttributeInstance> attributification$unreported;

    @Inject(method = "onAttributeModified", at = @At("HEAD"), cancellable = true)
    private void deferWhileCreating(AttributeInstance instance, CallbackInfo ci) {
        if (attributification$creating == 0) return;
        if (attributification$unreported == null) attributification$unreported = new ArrayList<>(4);
        if (!attributification$unreported.contains(instance)) attributification$unreported.add(instance);
        ci.cancel();
    }

    /** Reports the changes queued while a target was created, unless one is being created now. */
    @Unique
    private void attributification$reportDeferred() {
        ArrayList<AttributeInstance> unreported = attributification$unreported;
        if (unreported == null || attributification$creating != 0) return;
        attributification$unreported = null;
        for (AttributeInstance instance : unreported) {
            // A bidirectional source's own instance left the map when its record moved to the target
            if (attributes.containsValue(instance)) onAttributeModified(instance);
        }
    }

    /**
     * Creates the target of a mapping on an entity that has its source but not the target, once per map
     * and attribute: on a lookup of the source ({@code decision} is its decision), or of the target (also
     * while loading, so the target's saved record finds the instance it loads into). While the map loads, a
     * lookup of a source creates nothing: its base may still be loaded, and a target without a saved record
     * is then created from it afterwards.
     */
    @Unique
    private void attributification$ensureTarget(Object attribute, AttributeRedirects.Decision decision) {
        Object[] sources = AttributeRedirects.creatingSources(attribute);
        if (!decision.creates() && sources.length == 0) return;
        if (sources.length == 0 && attributification$isSuspended()) return;
        // The version the decision was made for (read before the unifier it came from)
        long version = decision.version();
        if (attributification$ensured == null || attributification$ensuredVersion != version) {
            attributification$ensured = new HashSet<>(4);
            attributification$ensuredVersion = version;
        }
        if (!attributification$ensured.add(attribute)) return;
        if (decision.creates()) attributification$createTarget(decision.target());
        if (sources.length > 0) attributification$createTarget(attribute);
    }

    /**
     * Adds the target instance when the map has a source of it (an instance or a default) and no target.
     * Its base comes from one source, the same whichever source or the target is looked up first: the first
     * of {@link AttributeRedirects#creatingSources} (ordered by attribute id) that this map has, converted by
     * that source's mapping ({@link AttributeRedirects#createdTargetBase}). Then the own instance of every
     * source moves to it ({@link #attributification$moveToCreated}). It reports its changes like the map's own
     * instances (sync and save), queued while it is created ({@link #attributification$creating}).
     */
    @Unique
    @SuppressWarnings("unchecked")
    private void attributification$createTarget(Object targetAttribute) {
        Holder<Attribute> target = (Holder<Attribute>) targetAttribute;
        if (attributes.get(target) != null || supplier.hasAttribute(target)) return;
        Object[] sources = AttributeRedirects.creatingSources(target);
        Holder<Attribute> baseSource = attributification$baseSource(sources);
        if (baseSource == null) return;
        AttributeRedirects.Decision decision = AttributeRedirects.decision(baseSource);
        if (!decision.creates() || decision.target() != target) return;
        AttributeInstance baseOwn = attributes.get(baseSource);
        double sourceBase = baseOwn != null ? baseOwn.getBaseValue() : supplier.getBaseValue(baseSource);
        attributification$creating++;
        try {
            AttributeInstance created = new AttributeInstance(target, instance -> onAttributeModified(instance));
            created.setBaseValue(AttributeRedirects.createdTargetBase(decision.mapping(), sourceBase, target.value().getDefaultValue()));
            attributes.put(target, created);
            for (Object source : sources) {
                AttributeInstance own = attributes.get(source);
                AttributeRedirects.Decision sourceDecision = AttributeRedirects.decision(source);
                if (own != null && sourceDecision.target() == target) {
                    attributification$moveToCreated(source, own, created, sourceDecision);
                }
            }
            if (AttributificationLogger.isInfoEnabled()) {
                AttributificationLogger.info("[AttributeContainer] Created " + AttributeUtils.getAttributeId(target) +
                    " (base " + created.getBaseValue() + ") on an entity that has " + decision.sourceId());
            }
        } finally {
            attributification$creating--;
        }
    }

    /** The source a created target takes its base from: the first of {@code sources} this map has, or null. */
    @Unique
    @SuppressWarnings("unchecked")
    private Holder<Attribute> attributification$baseSource(Object[] sources) {
        for (Object source : sources) {
            Holder<Attribute> s = (Holder<Attribute>) source;
            if (attributes.get(s) != null || supplier.hasAttribute(s)) return s;
        }
        return null;
    }

    /**
     * Moves what the source's own instance holds to the target created for it: its modifiers, converted
     * (a permanent one stays permanent, one the target already holds is dropped), so the source's value does
     * not jump and nothing is lost (modifiers added before a /reload, saved by 2.1.1 or on the fallback path).
     * A bidirectional source then loses its own instance: its lookups return the target, and it is not saved
     * and loaded again on top of the target.
     */
    @Unique
    private void attributification$moveToCreated(Object source, AttributeInstance own, AttributeInstance created,
                                                 AttributeRedirects.Decision decision) {
        for (AttributeModifier modifier : new ArrayList<>(own.getModifiers())) {
            boolean permanent = ((AttributeInstanceAccess) own).attributification$isPermanent(modifier);
            own.removeModifier(modifier.id());
            AttributeModifier converted = AttributeUtils.convertModifier(modifier, decision.mapping());
            if (created.getModifier(converted.id()) != null) continue;
            if (permanent) {
                created.addPermanentModifier(converted);
            } else {
                created.addTransientModifier(converted);
            }
        }
        if (decision.redirects()) attributes.remove(source);
    }

    /** Attributes the current load looked up (its saved records), between beforeLoad and afterLoad; null otherwise. */
    @Unique
    private HashSet<Object> attributification$loaded;

    @Override
    public void attributification$beforeLoad() {
        attributification$loaded = new HashSet<>();
    }

    @Override
    @SuppressWarnings("unchecked")
    public void attributification$afterLoad() {
        HashSet<Object> loaded = attributification$loaded;
        attributification$loaded = null;
        if (loaded == null) return;
        ModifierRedirect.clear();
        for (Object attribute : loaded) {
            AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
            if (!decision.creates()) continue;
            Holder<Attribute> target = decision.target();
            AttributeInstance own = attributes.get(attribute);
            if (own == null || supplier.hasAttribute(target)) continue;
            AttributeInstance created = attributes.get(target);
            if (created == null) {
                attributification$createTarget(target);
                continue;
            }
            attributification$creating++;
            try {
                // Created before the load (e.g. in the entity's constructor) and no saved record of its own: its base
                // follows the loaded base of the source it takes its base from (fullReplacement keeps the target's default)
                if (!loaded.contains(target) && !decision.mapping().isFullReplacement()
                    && attributification$baseSource(AttributeRedirects.creatingSources(target)) == attribute) {
                    created.setBaseValue(AttributeRedirects.createdTargetBase(decision.mapping(), own.getBaseValue(), target.value().getDefaultValue()));
                }
                attributification$moveToCreated(attribute, own, created, decision);
            } finally {
                attributification$creating--;
            }
        }
    }

    /**
     * Above zero while this map loads saved attributes or copies another map's ({@link AttributeMapLoadMixin}):
     * lookups then reach the real instances, and a redirected source resolves to none, so its saved record is
     * skipped instead of overwriting the target's base value and modifiers.
     */
    @Unique
    private int attributification$suspended;

    /**
     * Where the outermost suspension was made, when it is resumed by a RETURN hook (no MixinExtras): an
     * exception inside skips that hook, and a lookup that no longer finds the method on its stack ends it.
     */
    @Unique
    private Thread attributification$suspendedBy;

    @Unique
    private String attributification$suspendedIn;

    @Override
    public void attributification$suspend(String method) {
        ModifierRedirect.clear();
        if (attributification$suspended++ == 0) {
            attributification$suspendedBy = Thread.currentThread();
            attributification$suspendedIn = method;
        }
    }

    @Override
    public void attributification$resume() {
        ModifierRedirect.clear();
        if (attributification$suspended >= 1 && --attributification$suspended == 0) {
            attributification$endSuspension();
        }
    }

    @Unique
    private void attributification$endSuspension() {
        attributification$suspended = 0;
        attributification$suspendedBy = null;
        attributification$suspendedIn = null;
    }

    @Unique
    private boolean attributification$isSuspended() {
        if (attributification$suspended == 0) return false;
        String method = attributification$suspendedIn;
        if (method == null || attributification$suspendedBy != Thread.currentThread()) return true;
        if (AttributeRedirects.onStack(AttributeMap.class, method)) return true;
        // The suspending method threw past its RETURN hook: it is over, so is the suspension
        attributification$endSuspension();
        return false;
    }

    /**
     * A pending redirect is only for the operations on the instance right after the lookup. Collecting the
     * instances to sync or save (ClientboundUpdateAttributesPacket reads their base values) or resetting a
     * base value is not one of them, so they see target units.
     */
    //? if >=1.21.6 {
    /*@Inject(method = {"getAttributesToSync", "getAttributesToUpdate", "getSyncableAttributes", "pack", "resetBaseValue"}, at = @At("HEAD"), require = 5)
    *///?} else if >=1.21.4 {
    /*@Inject(method = {"getAttributesToSync", "getAttributesToUpdate", "getSyncableAttributes", "save", "resetBaseValue"}, at = @At("HEAD"), require = 5)
    *///?} else if >=1.21 {
    @Inject(method = {"getAttributesToSync", "getAttributesToUpdate", "getSyncableAttributes", "save"}, at = @At("HEAD"), require = 4)
    //?} else {
    /*@Inject(method = {"getDirtyAttributes", "getSyncableAttributes", "save"}, at = @At("HEAD"), require = 3)
    *///?}
    private void clearPendingBeforeRead(CallbackInfoReturnable<?> cir) {
        ModifierRedirect.clear();
        attributification$reportDeferred();
    }

    /**
     * getAttribute(source) → getAttribute(target)
     */
    @Inject(method = "getInstance", at = @At("HEAD"), cancellable = true)
    private void redirectAttribute(Holder<Attribute> attribute, CallbackInfoReturnable<AttributeInstance> cir) {
        ModifierRedirect.clear();
        if (attributification$loaded != null) attributification$loaded.add(attribute);
        AttributeRedirects.State state = AttributeRedirects.state(attribute);
        AttributeRedirects.Decision decision = state.decision();
        attributification$ensureTarget(attribute, decision);
        Object[] pastTargets = state.pastTargets();
        if (!decision.redirects() && !decision.forwards() && pastTargets.length == 0) return;
        if (attributification$isSuspended()) {
            // The record of a source whose target is the entity's own is skipped; with a target this map creates
            // (not in its supplier) it loads into the source's own instance and moves to the target after the load
            if (decision.redirects() && supplier.hasAttribute(decision.target())) cir.setReturnValue(null);
            return;
        }
        if (!AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;
            if (decision.forwards()) {
                // fullReplacement: the source keeps its own (frozen) instance, modifiers added to it go to the target
                Holder<Attribute> target = decision.target();
                AttributeInstance own = self.getInstance(attribute);
                AttributeInstance targetInstance = own != null && self.hasAttribute(target) ? self.getInstance(target) : null;
                if (targetInstance != null) {
                    AttributeRedirects.rememberTarget(state, target);
                    ModifierRedirect.forward(own, self, AttributeRedirects.lookupPartners(state, attribute, attribute),
                        targetInstance, decision.mapping());
                    cir.setReturnValue(own);
                    return;
                }
                // No target on this entity: the source works as a plain attribute, its modifiers stay on it
            }
            if (decision.redirects()) {
                Holder<Attribute> target = decision.target();
                // CRITICAL: Check if entity actually has the target attribute
                if (self.hasAttribute(target)) {
                    AttributeInstance targetInstance = self.getInstance(target);
                    if (targetInstance != null) {
                        if (AttributificationLogger.isInfoEnabled()) {
                            AttributificationLogger.info("[AttributeContainer] Redirected getCustomInstance: " +
                                decision.sourceId() + " -> " + AttributeUtils.getAttributeId(target));
                        }
                        AttributeRedirects.rememberTarget(state, target);
                        ModifierRedirect.set(targetInstance, self, decision.mapping(),
                            AttributeRedirects.lookupPartners(state, attribute, target));
                        cir.setReturnValue(targetInstance);
                        return;
                    }
                } else if (AttributificationLogger.isInfoEnabled()) {
                    String targetId = AttributeUtils.getAttributeId(target);
                    AttributificationLogger.infoOnce("missing " + decision.sourceId() + " " + targetId, "Some entities have no attribute " +
                        targetId + ", the target of " + decision.sourceId() + ": on them " + decision.sourceId() + " keeps its own value");
                }
            }
            if (pastTargets.length > 0) {
                // Not redirected now, but it was before (another mapping): removals also reach the earlier targets
                AttributeInstance own = self.getInstance(attribute);
                if (own != null) {
                    ModifierRedirect.set(own, self, null, AttributeRedirects.lookupPartners(state, attribute, attribute));
                }
                cir.setReturnValue(own);
            }
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /**
     * hasAttribute(source) → hasAttribute(target) || hasAttribute(source)
     */
    @Inject(method = "hasAttribute", at = @At("HEAD"), cancellable = true)
    private void redirectHasAttribute(Holder<Attribute> attribute, CallbackInfoReturnable<Boolean> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!decision.redirects() || attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            if (((AttributeMap) (Object) this).hasAttribute(decision.<Holder<Attribute>>target())) {
                cir.setReturnValue(true);
            }
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /**
     * hasModifier(source, id) → the target instance holds it || vanilla (modifiers added through the source sit on the target)
     */
    @Inject(method = "hasModifier", at = @At("HEAD"), cancellable = true)
    private void redirectHasModifier(
        Holder<Attribute> attribute,
        //? if >=1.21 {
        ResourceLocation id,
        //?} else {
        /*UUID id,
        *///?}
        CallbackInfoReturnable<Boolean> cir
    ) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!(decision.redirects() || decision.forwards()) || attributification$isSuspended()) return;
        AttributeInstance targetInstance = attributes.get(decision.<Holder<Attribute>>target());
        if (targetInstance != null && targetInstance.getModifier(id) != null) cir.setReturnValue(true);
    }

    /**
     * getModifierValue(source, id) → the target's modifier converted back to source units, if the target holds it
     */
    @Inject(method = "getModifierValue", at = @At("HEAD"), cancellable = true)
    private void redirectGetModifierValue(
        Holder<Attribute> attribute,
        //? if >=1.21 {
        ResourceLocation id,
        //?} else {
        /*UUID id,
        *///?}
        CallbackInfoReturnable<Double> cir
    ) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!(decision.redirects() || decision.forwards()) || attributification$isSuspended()) return;
        AttributeInstance targetInstance = attributes.get(decision.<Holder<Attribute>>target());
        AttributeModifier modifier = targetInstance != null ? targetInstance.getModifier(id) : null;
        if (modifier != null) cir.setReturnValue(modifierAmountInSourceUnits(decision.mapping(), modifier));
    }

    /**
     * Inverse of the modifier conversion: an amount that was divided by the conversion equivalence
     * (ADD_VALUE, or ADD_VALUE turned into the configured multiply operation) is multiplied back.
     * A multiply modifier that was added through the source as it was (only ADD_VALUE is converted) cannot
     * be told from a converted one: both keep the id and the operation, and the saved copy is the same.
     * It is multiplied back too.
     */
    @Unique
    private static double modifierAmountInSourceUnits(AttributeMappingEntry mapping, AttributeModifier modifier) {
        AttributeModifier.Operation op = modifier.operation();
        boolean converted = switch (mapping.getOperationConversionType()) {
            case ADDITION_TO_MULTIPLY_BASE -> op == AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
            case ADDITION_TO_MULTIPLY_TOTAL -> op == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
            default -> op == AttributeModifier.Operation.ADD_VALUE;
        };
        return converted ? modifier.amount() * mapping.getConversionEquivalence() : modifier.amount();
    }

    //? if >=1.21 {
    /**
     * removeAttributeModifiers reads the instances directly (no getInstance): modifiers of a redirected
     * source sit on the target (and on earlier targets after a /reload), so remove their ids there too.
     */
    @Inject(method = "removeAttributeModifiers", at = @At("HEAD"))
    private void removeRedirectedModifiers(Multimap<Holder<Attribute>, AttributeModifier> modifiers, CallbackInfo ci) {
        ModifierRedirect.clear();
        for (Map.Entry<Holder<Attribute>, Collection<AttributeModifier>> entry : modifiers.asMap().entrySet()) {
            Object[] partners = AttributeRedirects.removalPartners(AttributeRedirects.state(entry.getKey()), entry.getKey());
            if (partners.length == 0) continue;
            for (AttributeModifier modifier : entry.getValue()) {
                attributification$removeModifierFrom(partners, modifier.id(), null);
            }
        }
    }
    //?}

    @Override
    public void attributification$removeModifierFrom(Object[] partners, Object modifierId, AttributeInstance except) {
        for (Object partner : partners) {
            AttributeInstance instance = attributes.get(partner);
            if (instance != null && instance != except) {
                //? if >=1.21 {
                instance.removeModifier((ResourceLocation) modifierId);
                //?} else {
                /*instance.removeModifier((UUID) modifierId);
                *///?}
            }
        }
    }

    /**
     * getValue(source) → getValue(target) × equivalence (if bidirectional)
     */
    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void redirectGetValue(Holder<Attribute> attribute, CallbackInfoReturnable<Double> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        AttributeMappingEntry mapping = decision.mapping();
        // onlyVisualChange: return source value (no redirection)
        if (mapping == null || mapping.isOnlyVisualChange()) return;
        if (attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;
            String sourceId = decision.sourceId();

            // fullReplacement: return only base value (freeze source attribute), unless the entity has no target
            if (mapping.isFullReplacement()) {
                if (!decision.forwards() || !self.hasAttribute(decision.<Holder<Attribute>>target())) {
                    if (decision.forwards() && AttributificationLogger.isInfoEnabled()) {
                        String targetId = AttributeUtils.getAttributeId(decision.<Holder<Attribute>>target());
                        AttributificationLogger.infoOnce("missing " + sourceId + " " + targetId, "Some entities have no attribute " +
                            targetId + ", the target of " + sourceId + ": on them " + sourceId + " keeps its own value");
                    }
                    return;
                }
                double baseValue = self.getBaseValue(attribute);
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[AttributeContainer] Full replacement: " + sourceId +
                        " frozen at base value " + baseValue);
                }
                cir.setReturnValue(baseValue);
                return;
            }

            Holder<Attribute> target = decision.target();
            if (target == null || target == attribute) return;

            // CRITICAL: Check if entity actually has the target attribute before trying to access it
            if (!self.hasAttribute(target)) {
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.infoOnce("missing " + sourceId + " " + AttributeUtils.getAttributeId(target),
                        "Some entities have no attribute " + AttributeUtils.getAttributeId(target) + ", the target of " +
                        sourceId + ": on them " + sourceId + " keeps its own value");
                }
                return;
            }

            double targetValue = self.getValue(target);

            // unidirectional: return target value directly (no equivalence multiplication)
            if (mapping.isUnidirectional()) {
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[AttributeContainer] Unidirectional: " + sourceId +
                        " = " + targetValue + " (direct from " + AttributeUtils.getAttributeId(target) + ")");
                }
                cir.setReturnValue(targetValue);
                return;
            }

            // Bidirectional: Virtual value = (target - subtract) × equivalence
            targetValue = AttributeRedirects.toSource(mapping, targetValue);
            if (AttributificationLogger.isInfoEnabled()) {
                AttributificationLogger.info("[AttributeContainer] Virtual value: " + sourceId +
                    " = " + targetValue + " (from " + AttributeUtils.getAttributeId(target) + ")");
            }

            cir.setReturnValue(targetValue);
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /**
     * getBaseValue(source) → getBaseValue(target) × equivalence (if bidirectional)
     */
    @Inject(method = "getBaseValue", at = @At("HEAD"), cancellable = true)
    private void redirectGetBaseValue(Holder<Attribute> attribute, CallbackInfoReturnable<Double> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        AttributeMappingEntry mapping = decision.mapping();
        // onlyVisualChange / fullReplacement: return the source's own base value (no conversion)
        if (mapping == null || mapping.isOnlyVisualChange() || mapping.isFullReplacement()) return;
        Holder<Attribute> target = decision.target();
        if (target == null || target == attribute) return;
        if (attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;

            // CRITICAL: Check if entity actually has the target attribute before trying to access it
            if (!self.hasAttribute(target)) {
                if (AttributificationLogger.isInfoEnabled()) {
                    String sourceId = decision.sourceId();
                    AttributificationLogger.infoOnce("missing " + sourceId + " " + AttributeUtils.getAttributeId(target),
                        "Some entities have no attribute " + AttributeUtils.getAttributeId(target) + ", the target of " +
                        sourceId + ": on them " + sourceId + " keeps its own value");
                }
                return;
            }

            double targetBaseValue = self.getBaseValue(target);

            // unidirectional: return target base value directly (no equivalence)
            if (mapping.isUnidirectional()) {
                cir.setReturnValue(targetBaseValue);
                return;
            }

            // Bidirectional: apply equivalence
            cir.setReturnValue(AttributeRedirects.toSource(mapping, targetBaseValue));
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }
}
//?} else {
/*import com.google.common.collect.Multimap;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeInstanceAccess;
import dev.utherhel.attributification.util.AttributeMapAccess;
import dev.utherhel.attributification.util.AttributeRedirects;
import dev.utherhel.attributification.util.AttributeUtils;
import dev.utherhel.attributification.util.ModifierRedirect;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/^*
 * Redirects source → target. Decisions are cached per attribute in {@link AttributeRedirects}.
 ^/
@Mixin(AttributeMap.class)
public class AttributeContainerMixin implements AttributeMapAccess {

    @Shadow
    @Final
    private Map<Attribute, AttributeInstance> attributes;

    @Shadow
    @Final
    private AttributeSupplier supplier;

    @Shadow
    private void onAttributeModified(AttributeInstance instance) {
        throw new AssertionError();
    }

    /^*
     * Attributes this map already checked for a target to create ({@link #attributification$ensureTarget}),
     * for the unifier version in {@link #attributification$ensuredVersion}; null until a mapping that creates a
     * target is involved, so most maps never allocate it.
     ^/
    @Unique
    private HashSet<Object> attributification$ensured;

    @Unique
    private long attributification$ensuredVersion;

    /^*
     * Above zero while this map creates a target or moves a source's record to it: the changes reported then
     * (the created target, the source's moved modifiers) are queued instead of joining the sets of changed
     * instances, which a caller may be walking at that moment (LivingEntity#refreshDirtyAttributes reads values
     * while it walks them, and a read may create a target). They join at the next read of those sets
     * ({@link #clearPendingBeforeRead}). A map is used on its entity's thread, so a plain counter is enough.
     ^/
    @Unique
    private int attributification$creating;

    @Unique
    private ArrayList<AttributeInstance> attributification$unreported;

    @Inject(method = "onAttributeModified", at = @At("HEAD"), cancellable = true)
    private void deferWhileCreating(AttributeInstance instance, CallbackInfo ci) {
        if (attributification$creating == 0) return;
        if (attributification$unreported == null) attributification$unreported = new ArrayList<>(4);
        if (!attributification$unreported.contains(instance)) attributification$unreported.add(instance);
        ci.cancel();
    }

    /^* Reports the changes queued while a target was created, unless one is being created now. ^/
    @Unique
    private void attributification$reportDeferred() {
        ArrayList<AttributeInstance> unreported = attributification$unreported;
        if (unreported == null || attributification$creating != 0) return;
        attributification$unreported = null;
        for (AttributeInstance instance : unreported) {
            // A bidirectional source's own instance left the map when its record moved to the target
            if (attributes.containsValue(instance)) onAttributeModified(instance);
        }
    }

    /^*
     * Creates the target of a mapping on an entity that has its source but not the target, once per map
     * and attribute: on a lookup of the source ({@code decision} is its decision), or of the target (also
     * while loading, so the target's saved record finds the instance it loads into). While the map loads, a
     * lookup of a source creates nothing: its base may still be loaded, and a target without a saved record
     * is then created from it afterwards.
     ^/
    @Unique
    private void attributification$ensureTarget(Object attribute, AttributeRedirects.Decision decision) {
        Object[] sources = AttributeRedirects.creatingSources(attribute);
        if (!decision.creates() && sources.length == 0) return;
        if (sources.length == 0 && attributification$isSuspended()) return;
        // The version the decision was made for (read before the unifier it came from)
        long version = decision.version();
        if (attributification$ensured == null || attributification$ensuredVersion != version) {
            attributification$ensured = new HashSet<>(4);
            attributification$ensuredVersion = version;
        }
        if (!attributification$ensured.add(attribute)) return;
        if (decision.creates()) attributification$createTarget(decision.target());
        if (sources.length > 0) attributification$createTarget(attribute);
    }

    /^*
     * Adds the target instance when the map has a source of it (an instance or a default) and no target.
     * Its base comes from one source, the same whichever source or the target is looked up first: the first
     * of {@link AttributeRedirects#creatingSources} (ordered by attribute id) that this map has, converted by
     * that source's mapping ({@link AttributeRedirects#createdTargetBase}). Then the own instance of every
     * source moves to it ({@link #attributification$moveToCreated}). It reports its changes like the map's own
     * instances (sync and save), queued while it is created ({@link #attributification$creating}).
     ^/
    @Unique
    @SuppressWarnings("unchecked")
    private void attributification$createTarget(Object targetAttribute) {
        Attribute target = (Attribute) targetAttribute;
        if (attributes.get(target) != null || supplier.hasAttribute(target)) return;
        Object[] sources = AttributeRedirects.creatingSources(target);
        Attribute baseSource = attributification$baseSource(sources);
        if (baseSource == null) return;
        AttributeRedirects.Decision decision = AttributeRedirects.decision(baseSource);
        if (!decision.creates() || decision.target() != target) return;
        AttributeInstance baseOwn = attributes.get(baseSource);
        double sourceBase = baseOwn != null ? baseOwn.getBaseValue() : supplier.getBaseValue(baseSource);
        attributification$creating++;
        try {
            AttributeInstance created = new AttributeInstance(target, instance -> onAttributeModified(instance));
            created.setBaseValue(AttributeRedirects.createdTargetBase(decision.mapping(), sourceBase, target.getDefaultValue()));
            attributes.put(target, created);
            for (Object source : sources) {
                AttributeInstance own = attributes.get(source);
                AttributeRedirects.Decision sourceDecision = AttributeRedirects.decision(source);
                if (own != null && sourceDecision.target() == target) {
                    attributification$moveToCreated(source, own, created, sourceDecision);
                }
            }
            if (AttributificationLogger.isInfoEnabled()) {
                AttributificationLogger.info("[AttributeContainer] Created " + AttributeUtils.getAttributeId(target) +
                    " (base " + created.getBaseValue() + ") on an entity that has " + decision.sourceId());
            }
        } finally {
            attributification$creating--;
        }
    }

    /^* The source a created target takes its base from: the first of {@code sources} this map has, or null. ^/
    @Unique
    @SuppressWarnings("unchecked")
    private Attribute attributification$baseSource(Object[] sources) {
        for (Object source : sources) {
            Attribute s = (Attribute) source;
            if (attributes.get(s) != null || supplier.hasAttribute(s)) return s;
        }
        return null;
    }

    /^*
     * Moves what the source's own instance holds to the target created for it: its modifiers, converted
     * (a permanent one stays permanent, one the target already holds is dropped), so the source's value does
     * not jump and nothing is lost (modifiers added before a /reload, saved by 2.1.1 or on the fallback path).
     * A bidirectional source then loses its own instance: its lookups return the target, and it is not saved
     * and loaded again on top of the target.
     ^/
    @Unique
    private void attributification$moveToCreated(Object source, AttributeInstance own, AttributeInstance created,
                                                 AttributeRedirects.Decision decision) {
        for (AttributeModifier modifier : new ArrayList<>(own.getModifiers())) {
            boolean permanent = ((AttributeInstanceAccess) own).attributification$isPermanent(modifier);
            own.removeModifier(modifier.getId());
            AttributeModifier converted = AttributeUtils.convertModifier(modifier, decision.mapping());
            if (created.getModifier(converted.getId()) != null) continue;
            if (permanent) {
                created.addPermanentModifier(converted);
            } else {
                created.addTransientModifier(converted);
            }
        }
        if (decision.redirects()) attributes.remove(source);
    }

    /^* Attributes the current load looked up (its saved records), between beforeLoad and afterLoad; null otherwise. ^/
    @Unique
    private HashSet<Object> attributification$loaded;

    @Override
    public void attributification$beforeLoad() {
        attributification$loaded = new HashSet<>();
    }

    @Override
    @SuppressWarnings("unchecked")
    public void attributification$afterLoad() {
        HashSet<Object> loaded = attributification$loaded;
        attributification$loaded = null;
        if (loaded == null) return;
        ModifierRedirect.clear();
        for (Object attribute : loaded) {
            AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
            if (!decision.creates()) continue;
            Attribute target = decision.target();
            AttributeInstance own = attributes.get(attribute);
            if (own == null || supplier.hasAttribute(target)) continue;
            AttributeInstance created = attributes.get(target);
            if (created == null) {
                attributification$createTarget(target);
                continue;
            }
            attributification$creating++;
            try {
                // Created before the load (e.g. in the entity's constructor) and no saved record of its own: its base
                // follows the loaded base of the source it takes its base from (fullReplacement keeps the target's default)
                if (!loaded.contains(target) && !decision.mapping().isFullReplacement()
                    && attributification$baseSource(AttributeRedirects.creatingSources(target)) == attribute) {
                    created.setBaseValue(AttributeRedirects.createdTargetBase(decision.mapping(), own.getBaseValue(), target.getDefaultValue()));
                }
                attributification$moveToCreated(attribute, own, created, decision);
            } finally {
                attributification$creating--;
            }
        }
    }

    /^*
     * Above zero while this map loads saved attributes or copies another map's ({@link AttributeMapLoadMixin}):
     * lookups then reach the real instances, and a redirected source resolves to none, so its saved record is
     * skipped instead of overwriting the target's base value and modifiers.
     ^/
    @Unique
    private int attributification$suspended;

    /^*
     * Where the outermost suspension was made, when it is resumed by a RETURN hook (no MixinExtras): an
     * exception inside skips that hook, and a lookup that no longer finds the method on its stack ends it.
     ^/
    @Unique
    private Thread attributification$suspendedBy;

    @Unique
    private String attributification$suspendedIn;

    @Override
    public void attributification$suspend(String method) {
        ModifierRedirect.clear();
        if (attributification$suspended++ == 0) {
            attributification$suspendedBy = Thread.currentThread();
            attributification$suspendedIn = method;
        }
    }

    @Override
    public void attributification$resume() {
        ModifierRedirect.clear();
        if (attributification$suspended >= 1 && --attributification$suspended == 0) {
            attributification$endSuspension();
        }
    }

    @Unique
    private void attributification$endSuspension() {
        attributification$suspended = 0;
        attributification$suspendedBy = null;
        attributification$suspendedIn = null;
    }

    @Unique
    private boolean attributification$isSuspended() {
        if (attributification$suspended == 0) return false;
        String method = attributification$suspendedIn;
        if (method == null || attributification$suspendedBy != Thread.currentThread()) return true;
        if (AttributeRedirects.onStack(AttributeMap.class, method)) return true;
        // The suspending method threw past its RETURN hook: it is over, so is the suspension
        attributification$endSuspension();
        return false;
    }

    /^*
     * A pending redirect is only for the operations on the instance right after the lookup. Collecting the
     * instances to sync or save (the attribute update packet reads their base values) is not one of them,
     * so they see target units.
     ^/
    @Inject(method = {"getDirtyAttributes", "getSyncableAttributes", "save"}, at = @At("HEAD"), require = 3)
    private void clearPendingBeforeRead(CallbackInfoReturnable<?> cir) {
        ModifierRedirect.clear();
        attributification$reportDeferred();
    }

    /^*
     * getAttribute(source) → getAttribute(target)
     ^/
    @Inject(method = "getInstance(Lnet/minecraft/world/entity/ai/attributes/Attribute;)Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;", at = @At("HEAD"), cancellable = true)
    private void redirectAttribute(Attribute attribute, CallbackInfoReturnable<AttributeInstance> cir) {
        ModifierRedirect.clear();
        if (attributification$loaded != null) attributification$loaded.add(attribute);
        AttributeRedirects.State state = AttributeRedirects.state(attribute);
        AttributeRedirects.Decision decision = state.decision();
        attributification$ensureTarget(attribute, decision);
        Object[] pastTargets = state.pastTargets();
        if (!decision.redirects() && !decision.forwards() && pastTargets.length == 0) return;
        if (attributification$isSuspended()) {
            // The record of a source whose target is the entity's own is skipped; with a target this map creates
            // (not in its supplier) it loads into the source's own instance and moves to the target after the load
            if (decision.redirects() && supplier.hasAttribute(decision.target())) cir.setReturnValue(null);
            return;
        }
        if (!AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;
            if (decision.forwards()) {
                // fullReplacement: the source keeps its own (frozen) instance, modifiers added to it go to the target
                Attribute target = decision.target();
                AttributeInstance own = self.getInstance(attribute);
                AttributeInstance targetInstance = own != null && self.hasAttribute(target) ? self.getInstance(target) : null;
                if (targetInstance != null) {
                    AttributeRedirects.rememberTarget(state, target);
                    ModifierRedirect.forward(own, self, AttributeRedirects.lookupPartners(state, attribute, attribute),
                        targetInstance, decision.mapping());
                    cir.setReturnValue(own);
                    return;
                }
                // No target on this entity: the source works as a plain attribute, its modifiers stay on it
            }
            if (decision.redirects()) {
                Attribute target = decision.target();
                // CRITICAL: Check if entity actually has the target attribute
                if (self.hasAttribute(target)) {
                    AttributeInstance targetInstance = self.getInstance(target);
                    if (targetInstance != null) {
                        if (AttributificationLogger.isInfoEnabled()) {
                            AttributificationLogger.info("[AttributeContainer] Redirected getCustomInstance: " +
                                decision.sourceId() + " -> " + AttributeUtils.getAttributeId(target));
                        }
                        AttributeRedirects.rememberTarget(state, target);
                        ModifierRedirect.set(targetInstance, self, decision.mapping(),
                            AttributeRedirects.lookupPartners(state, attribute, target));
                        cir.setReturnValue(targetInstance);
                        return;
                    }
                } else if (AttributificationLogger.isInfoEnabled()) {
                    String targetId = AttributeUtils.getAttributeId(target);
                    AttributificationLogger.infoOnce("missing " + decision.sourceId() + " " + targetId, "Some entities have no attribute " +
                        targetId + ", the target of " + decision.sourceId() + ": on them " + decision.sourceId() + " keeps its own value");
                }
            }
            if (pastTargets.length > 0) {
                // Not redirected now, but it was before (another mapping): removals also reach the earlier targets
                AttributeInstance own = self.getInstance(attribute);
                if (own != null) {
                    ModifierRedirect.set(own, self, null, AttributeRedirects.lookupPartners(state, attribute, attribute));
                }
                cir.setReturnValue(own);
            }
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /^*
     * hasAttribute(source) → hasAttribute(target) || hasAttribute(source)
     ^/
    @Inject(method = "hasAttribute(Lnet/minecraft/world/entity/ai/attributes/Attribute;)Z", at = @At("HEAD"), cancellable = true)
    private void redirectHasAttribute(Attribute attribute, CallbackInfoReturnable<Boolean> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!decision.redirects() || attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            if (((AttributeMap) (Object) this).hasAttribute(decision.<Attribute>target())) {
                cir.setReturnValue(true);
            }
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /^*
     * hasModifier(source, id) → the target instance holds it || vanilla (modifiers added through the source sit on the target)
     ^/
    @Inject(method = "hasModifier(Lnet/minecraft/world/entity/ai/attributes/Attribute;Ljava/util/UUID;)Z", at = @At("HEAD"), cancellable = true)
    private void redirectHasModifier(
        Attribute attribute,
        UUID id,
        CallbackInfoReturnable<Boolean> cir
    ) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!(decision.redirects() || decision.forwards()) || attributification$isSuspended()) return;
        AttributeInstance targetInstance = attributes.get(decision.<Attribute>target());
        if (targetInstance != null && targetInstance.getModifier(id) != null) cir.setReturnValue(true);
    }

    /^*
     * getModifierValue(source, id) → the target's modifier converted back to source units, if the target holds it
     ^/
    @Inject(method = "getModifierValue(Lnet/minecraft/world/entity/ai/attributes/Attribute;Ljava/util/UUID;)D", at = @At("HEAD"), cancellable = true)
    private void redirectGetModifierValue(
        Attribute attribute,
        UUID id,
        CallbackInfoReturnable<Double> cir
    ) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        if (!(decision.redirects() || decision.forwards()) || attributification$isSuspended()) return;
        AttributeInstance targetInstance = attributes.get(decision.<Attribute>target());
        AttributeModifier modifier = targetInstance != null ? targetInstance.getModifier(id) : null;
        if (modifier != null) cir.setReturnValue(modifierAmountInSourceUnits(decision.mapping(), modifier));
    }

    /^*
     * Inverse of the modifier conversion: an amount that was divided by the conversion equivalence
     * (ADDITION, or ADDITION turned into the configured multiply operation) is multiplied back.
     * A multiply modifier that was added through the source as it was (only ADDITION is converted) cannot
     * be told from a converted one: both keep the id and the operation, and the saved copy is the same.
     * It is multiplied back too.
     ^/
    @Unique
    private static double modifierAmountInSourceUnits(AttributeMappingEntry mapping, AttributeModifier modifier) {
        AttributeModifier.Operation op = modifier.getOperation();
        boolean converted = switch (mapping.getOperationConversionType()) {
            case ADDITION_TO_MULTIPLY_BASE -> op == AttributeModifier.Operation.MULTIPLY_BASE;
            case ADDITION_TO_MULTIPLY_TOTAL -> op == AttributeModifier.Operation.MULTIPLY_TOTAL;
            default -> op == AttributeModifier.Operation.ADDITION;
        };
        return converted ? modifier.getAmount() * mapping.getConversionEquivalence() : modifier.getAmount();
    }

    /^*
     * removeAttributeModifiers reads the instances directly (no getInstance): modifiers of a redirected
     * source sit on the target (and on earlier targets after a /reload), so remove their ids there too.
     ^/
    @Inject(method = "removeAttributeModifiers", at = @At("HEAD"))
    private void removeRedirectedModifiers(Multimap<Attribute, AttributeModifier> modifiers, CallbackInfo ci) {
        ModifierRedirect.clear();
        for (Map.Entry<Attribute, Collection<AttributeModifier>> entry : modifiers.asMap().entrySet()) {
            Object[] partners = AttributeRedirects.removalPartners(AttributeRedirects.state(entry.getKey()), entry.getKey());
            if (partners.length == 0) continue;
            for (AttributeModifier modifier : entry.getValue()) {
                attributification$removeModifierFrom(partners, modifier.getId(), null);
            }
        }
    }

    @Override
    public void attributification$removeModifierFrom(Object[] partners, Object modifierId, AttributeInstance except) {
        for (Object partner : partners) {
            AttributeInstance instance = attributes.get(partner);
            if (instance != null && instance != except) {
                instance.removeModifier((UUID) modifierId);
            }
        }
    }

    /^*
     * getValue(source) → getValue(target) × equivalence (if bidirectional)
     ^/
    @Inject(method = "getValue(Lnet/minecraft/world/entity/ai/attributes/Attribute;)D", at = @At("HEAD"), cancellable = true)
    private void redirectGetValue(Attribute attribute, CallbackInfoReturnable<Double> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        AttributeMappingEntry mapping = decision.mapping();
        // onlyVisualChange: return source value (no redirection)
        if (mapping == null || mapping.isOnlyVisualChange()) return;
        if (attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;
            String sourceId = decision.sourceId();

            // fullReplacement: return only base value (freeze source attribute), unless the entity has no target
            if (mapping.isFullReplacement()) {
                if (!decision.forwards() || !self.hasAttribute(decision.<Attribute>target())) {
                    if (decision.forwards() && AttributificationLogger.isInfoEnabled()) {
                        String targetId = AttributeUtils.getAttributeId(decision.<Attribute>target());
                        AttributificationLogger.infoOnce("missing " + sourceId + " " + targetId, "Some entities have no attribute " +
                            targetId + ", the target of " + sourceId + ": on them " + sourceId + " keeps its own value");
                    }
                    return;
                }
                double baseValue = self.getBaseValue(attribute);
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[AttributeContainer] Full replacement: " + sourceId +
                        " frozen at base value " + baseValue);
                }
                cir.setReturnValue(baseValue);
                return;
            }

            Attribute target = decision.target();
            if (target == null || target == attribute) return;

            // CRITICAL: Check if entity actually has the target attribute before trying to access it
            if (!self.hasAttribute(target)) {
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.infoOnce("missing " + sourceId + " " + AttributeUtils.getAttributeId(target),
                        "Some entities have no attribute " + AttributeUtils.getAttributeId(target) + ", the target of " +
                        sourceId + ": on them " + sourceId + " keeps its own value");
                }
                return;
            }

            double targetValue = self.getValue(target);

            // unidirectional: return target value directly (no equivalence multiplication)
            if (mapping.isUnidirectional()) {
                if (AttributificationLogger.isInfoEnabled()) {
                    AttributificationLogger.info("[AttributeContainer] Unidirectional: " + sourceId +
                        " = " + targetValue + " (direct from " + AttributeUtils.getAttributeId(target) + ")");
                }
                cir.setReturnValue(targetValue);
                return;
            }

            // Bidirectional: Virtual value = (target - subtract) × equivalence
            targetValue = AttributeRedirects.toSource(mapping, targetValue);
            if (AttributificationLogger.isInfoEnabled()) {
                AttributificationLogger.info("[AttributeContainer] Virtual value: " + sourceId +
                    " = " + targetValue + " (from " + AttributeUtils.getAttributeId(target) + ")");
            }

            cir.setReturnValue(targetValue);
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }

    /^*
     * getBaseValue(source) → getBaseValue(target) × equivalence (if bidirectional)
     ^/
    @Inject(method = "getBaseValue", at = @At("HEAD"), cancellable = true)
    private void redirectGetBaseValue(Attribute attribute, CallbackInfoReturnable<Double> cir) {
        ModifierRedirect.clear();
        AttributeRedirects.Decision decision = AttributeRedirects.decision(attribute);
        attributification$ensureTarget(attribute, decision);
        AttributeMappingEntry mapping = decision.mapping();
        // onlyVisualChange / fullReplacement: return the source's own base value (no conversion)
        if (mapping == null || mapping.isOnlyVisualChange() || mapping.isFullReplacement()) return;
        Attribute target = decision.target();
        if (target == null || target == attribute) return;
        if (attributification$isSuspended() || !AttributeRedirects.enter(attribute)) return;
        try {
            AttributeMap self = (AttributeMap) (Object) this;

            // CRITICAL: Check if entity actually has the target attribute before trying to access it
            if (!self.hasAttribute(target)) {
                if (AttributificationLogger.isInfoEnabled()) {
                    String sourceId = decision.sourceId();
                    AttributificationLogger.infoOnce("missing " + sourceId + " " + AttributeUtils.getAttributeId(target),
                        "Some entities have no attribute " + AttributeUtils.getAttributeId(target) + ", the target of " +
                        sourceId + ": on them " + sourceId + " keeps its own value");
                }
                return;
            }

            double targetBaseValue = self.getBaseValue(target);

            // unidirectional: return target base value directly (no equivalence)
            if (mapping.isUnidirectional()) {
                cir.setReturnValue(targetBaseValue);
                return;
            }

            // Bidirectional: apply equivalence
            cir.setReturnValue(AttributeRedirects.toSource(mapping, targetBaseValue));
        } finally {
            AttributeRedirects.exit(attribute);
        }
    }
}
*///?}
