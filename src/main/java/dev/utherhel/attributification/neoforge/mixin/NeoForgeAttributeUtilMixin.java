package dev.utherhel.attributification.neoforge.mixin;

//? if neoforge && >=1.21 {
/*import com.google.common.collect.LinkedListMultimap;
import com.google.common.collect.Multimap;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.kikugie.fletching_table.mixin.MixinEnvironment;
import dev.utherhel.attributification.Attributifaction;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.AttributeUnifier;
import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.util.AttributeUtils;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.util.AttributeTooltipContext;
import net.neoforged.neoforge.common.util.AttributeUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.Map;
import java.util.function.Consumer;

/^*
 * NeoForge-specific mixin that intercepts {@link AttributeUtil#applyTextFor}
 * to convert source → target attribute modifiers in tooltip rendering.
 * <p>
 * On NeoForge, tooltips are rendered via {@code AttributeUtil.applyTextFor()} and NOT
 * via the vanilla {@code ItemStack.applyAttributeModifier()} path in all cases.
 * Without this mixin, unified attributes would appear with the source name
 * and unconverted values in NeoForge tooltips.
 * <p>
 * The item's own modifiers usually arrive here already converted by
 * {@code AttributificationNeoForgeEvents} (ItemAttributeModifierEvent, fired by
 * {@code ItemStack.getAttributeModifiers()}); a converted target is not a source again, so nothing is
 * converted twice. What this mixin still converts: enchantment modifiers
 * ({@code EnchantmentHelper.forEachModifier}, which bypasses the event) and maps that other mods pass to
 * {@code applyTextFor} themselves.
 ^/
@Mixin(AttributeUtil.class)
@MixinEnvironment(value = "neoforge", type = MixinEnvironment.Env.CLIENT)
public class NeoForgeAttributeUtilMixin {

    @Unique
    private static final ThreadLocal<Boolean> isProcessing = ThreadLocal.withInitial(() -> false);

    /^*
     * Wraps {@code applyTextFor} to convert source → target modifiers before tooltip rendering.
     * The caller's map is never changed (it is public API and may be immutable): when something is
     * converted, the original method gets a copy with the converted entries in the same order.
     ^/
    @WrapMethod(method = "applyTextFor")
    private static void wrapApplyTextFor(
            ItemStack stack,
            Consumer<Component> tooltip,
            Multimap<Holder<Attribute>, AttributeModifier> modifierMap,
            AttributeTooltipContext ctx,
            Operation<Void> original
    ) {
        if (Boolean.TRUE.equals(isProcessing.get())) {
            original.call(stack, tooltip, modifierMap, ctx);
            return;
        }

        isProcessing.set(true);
        try {
            AttributeUnifier unifier = Attributifaction.getAttributeUnifier();
            if (unifier == null || modifierMap.isEmpty()) {
                original.call(stack, tooltip, modifierMap, ctx);
                return;
            }

            // Built lazily: most tooltips have nothing to convert, and those keep the caller's map
            Multimap<Holder<Attribute>, AttributeModifier> converted = null;
            int index = 0;

            for (Map.Entry<Holder<Attribute>, AttributeModifier> entry : modifierMap.entries()) {
                Holder<Attribute> attribute = entry.getKey();
                AttributeModifier modifier = entry.getValue();
                Holder<Attribute> newAttribute = attribute;
                AttributeModifier newModifier = modifier;

                String sourceId = AttributeUtils.getAttributeId(attribute);
                AttributeMappingEntry mapping = sourceId != null && unifier.shouldUnify(sourceId)
                    ? unifier.getMapping(sourceId) : null;
                Holder<Attribute> targetAttr = mapping != null
                    ? AttributeUtils.getFirstAvailableAttribute(mapping.getTargetAttributes()) : null;

                if (targetAttr != null) {
                    newAttribute = targetAttr;
                    if (mapping.isOnlyVisualChange()) {
                        // Show with target name but original value
                        if (AttributificationLogger.isInfoEnabled()) {
                            AttributificationLogger.info("[NeoForgeTooltip] Visual change: " + sourceId + " -> " + AttributeUtils.getAttributeId(targetAttr));
                        }
                    } else {
                        // Convert modifier value and operation
                        newModifier = AttributeUtils.convertModifier(modifier, mapping);
                        if (AttributificationLogger.isInfoEnabled()) {
                            AttributificationLogger.info("[NeoForgeTooltip] Converted: " + sourceId + " -> " +
                                AttributeUtils.getAttributeId(targetAttr) + ", value: " + modifier.amount() + " -> " + newModifier.amount());
                        }
                    }
                }

                if (converted == null && (newAttribute != attribute || newModifier != modifier)) {
                    // First change: copy the entries before it unchanged
                    converted = LinkedListMultimap.create(modifierMap.size());
                    int copied = 0;
                    for (Map.Entry<Holder<Attribute>, AttributeModifier> before : modifierMap.entries()) {
                        if (copied++ >= index) break;
                        converted.put(before.getKey(), before.getValue());
                    }
                }
                if (converted != null) {
                    converted.put(newAttribute, newModifier);
                }
                index++;
            }

            // Call original with the converted copy, or the caller's map when nothing changed
            original.call(stack, tooltip, converted != null ? converted : modifierMap, ctx);
        } finally {
            isProcessing.remove();
        }
    }
}
*///?}
