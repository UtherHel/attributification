package dev.utherhel.attributification.util;

//? if >=1.20.5 {
import dev.utherhel.attributification.config.AttributeMappingEntry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

/**
 * Utility class for common attribute operations used across mixins.
 * Provides shared caching to avoid repeated registry lookups.
 * 
 * This class centralizes attribute ID lookups that were previously duplicated
 * across multiple mixins, improving performance and reducing code duplication.
 */
public class AttributeUtils {
    
    // Cache for parsed attribute ids; Optional.empty() remembers an id that is not a valid resource location
    private static final ConcurrentHashMap<String, Optional<ResourceLocation>> identifierCache = new ConcurrentHashMap<>();
    
    // Shared cache for RegistryEntry<EntityAttribute> -> String ID mapping (used by all mixins)
    // This avoids repeated registry lookups in hot paths
    private static final ConcurrentHashMap<Holder<Attribute>, String> attributeIdCache = new ConcurrentHashMap<>();
    
    // Cache for Attribute -> String ID (getAttributeIdDirect, called for every getDescriptionId);
    // only registered attributes are cached, so one looked up before its registration is not stuck as null
    private static final ConcurrentHashMap<Attribute, String> directIdCache = new ConcurrentHashMap<>();

    // Private constructor to prevent instantiation
    private AttributeUtils() {
        throw new UnsupportedOperationException("Utility class");
    }
    
    /**
     * Gets the string ID for a RegistryEntry<EntityAttribute> (e.g., "minecraft:generic.attack_damage").
     * Uses shared cache to avoid repeated registry lookups.
     * Returns null if attribute is not registered.
     * 
     * This method is called frequently in mixins, so caching is critical for performance.
     * 
     * @param attribute The attribute registry entry to get the ID for
     * @return The string ID of the attribute, or null if not registered
     */
    public static String getAttributeId(Holder<Attribute> attribute) {
        if (attribute == null) {
            return null;
        }
        
        return attributeIdCache.computeIfAbsent(attribute, attr -> 
            attr.unwrapKey().map(key -> key.
                //? if >=1.21.11 {
                /*identifier()
                *///?} else {
                location()
                //?}
                .toString()).orElse(null)
        );
    }
    
    /**
     * Gets the string ID for an EntityAttribute (e.g., "minecraft:generic.attack_damage").
     * This is a helper method for mixins that work with EntityAttribute directly (not RegistryEntry).
     * Registered attributes are cached.
     * 
     * @param attribute The attribute to get the ID for
     * @return The string ID of the attribute, or null if not registered
     */
    public static String getAttributeIdDirect(Attribute attribute) {
        if (attribute == null) {
            return null;
        }
        
        String cached = directIdCache.get(attribute);
        if (cached != null) {
            return cached;
        }

        ResourceLocation id = BuiltInRegistries.ATTRIBUTE.getKey(attribute);
        if (id == null) {
            return null;
        }
        String result = id.toString();
        directIdCache.put(attribute, result);
        return result;
    }
    
    /**
     * Gets RegistryEntry<EntityAttribute> by its string ID (e.g., "minecraft:generic.attack_damage").
     * Returns null if attribute doesn't exist or ID is invalid.
     * 
     * @param attributeId The string ID of the attribute
     * @return The RegistryEntry<EntityAttribute>, or null if not found
     */
    public static Holder<Attribute> getAttributeByName(String attributeId) {
        if (attributeId == null || attributeId.isEmpty()) {
            return null;
        }
        
        // tryParse returns null instead of throwing, so an invalid id is parsed once and remembered
        ResourceLocation location = identifierCache
            .computeIfAbsent(attributeId, id -> Optional.ofNullable(ResourceLocation.tryParse(id)))
            .orElse(null);
        if (location == null) {
            return null;
        }

        try {
            //? if >=1.21.2 {
            /*return BuiltInRegistries.ATTRIBUTE.get(location).orElse(null);
            *///?} else {
            return BuiltInRegistries.ATTRIBUTE.getHolder(location).orElse(null);
            //?}
        } catch (Exception e) {
            return null;
        }
    }
    
    /**
     * Gets first available attribute from list (fallback logic).
     * Used for target attributes with comma-separated fallbacks.
     * 
     * Example: "primary:attribute, fallback:attribute"
     * Returns first attribute that exists in the registry.
     * 
     * NOTE: This method is called frequently, so callers should cache the result.
     * 
     * @param attributeIds List of attribute IDs to try
     * @return First available attribute, or null if none found
     */
    public static Holder<Attribute> getFirstAvailableAttribute(List<String> attributeIds) {
        if (attributeIds == null || attributeIds.isEmpty()) {
            return null;
        }
        
        for (String attributeId : attributeIds) {
            Holder<Attribute> attribute = getAttributeByName(attributeId);
            if (attribute != null) {
                return attribute;
            }
        }
        
        return null;
    }
    
    /**
     * Gets EntityAttribute value from RegistryEntry.
     * 
     * @param entry The registry entry
     * @return The EntityAttribute value, or null if entry is null
     */
    public static Attribute getValue(Holder<Attribute> entry) {
        return entry != null ? entry.value() : null;
    }
    
    /**
     * The amount of a source modifier converted for its target: an ADD_VALUE amount is divided by the
     * mapping's conversion equivalence; multiplier amounts are kept as they are.
     */
    public static double convertAmount(AttributeModifier.Operation operation, double amount, AttributeMappingEntry mapping) {
        return operation == AttributeModifier.Operation.ADD_VALUE ? amount / mapping.getConversionEquivalence() : amount;
    }

    /**
     * The operation of a source modifier converted for its target: only ADD_VALUE changes, according to the
     * mapping's operation conversion type.
     */
    public static AttributeModifier.Operation convertOperation(AttributeModifier.Operation operation, AttributeMappingEntry mapping) {
        if (operation != AttributeModifier.Operation.ADD_VALUE) {
            return operation;
        }
        switch (mapping.getOperationConversionType()) {
            case ADDITION_TO_MULTIPLY_BASE:
                return AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
            case ADDITION_TO_MULTIPLY_TOTAL:
                return AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
            case DEFAULT:
            default:
                return operation;
        }
    }

    /**
     * A copy of the modifier with its amount and operation converted for the mapping's target
     * ({@link #convertAmount}, {@link #convertOperation}); the id (and name) are kept.
     */
    public static AttributeModifier convertModifier(AttributeModifier modifier, AttributeMappingEntry mapping) {
        AttributeModifier.Operation op = modifier.operation();
        double value = convertAmount(op, modifier.amount(), mapping);
        op = convertOperation(op, mapping);
        //? if >=1.21 {
        return new AttributeModifier(modifier.id(), value, op);
        //?} else {
        /*return new AttributeModifier(modifier.id(), modifier.name(), value, op);
        *///?}
    }

    /**
     * Clears all caches. Called when config is reloaded.
     * This ensures that any changes to attribute registrations are picked up.
     */
    public static void clearCaches() {
        int idCacheSize = attributeIdCache.size();
        int identifierCacheSize = identifierCache.size();
        int directIdCacheSize = directIdCache.size();
        
        attributeIdCache.clear();
        identifierCache.clear();
        directIdCache.clear();
        
        if (dev.utherhel.attributification.AttributificationLogger.isInfoEnabled()) {
            dev.utherhel.attributification.AttributificationLogger.info(
                "Cleared AttributeUtils caches (attributeId: " + idCacheSize +
                " entries, identifier: " + identifierCacheSize + " entries, direct id: " +
                directIdCacheSize + " entries)"
            );
        }
    }
}
//?} else {
/*import dev.utherhel.attributification.config.AttributeMappingEntry;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;

/^*
 * Utility class for common attribute operations used across mixins.
 * Provides shared caching to avoid repeated registry lookups.
 * 
 * This class centralizes attribute ID lookups that were previously duplicated
 * across multiple mixins, improving performance and reducing code duplication.
 ^/
public class AttributeUtils {
    
    // Cache for parsed attribute ids; Optional.empty() remembers an id that is not a valid resource location
    private static final ConcurrentHashMap<String, Optional<ResourceLocation>> identifierCache = new ConcurrentHashMap<>();
    
    // Shared cache for EntityAttribute -> String ID mapping (used by all mixins)
    // This avoids repeated registry lookups in hot paths
    private static final ConcurrentHashMap<Attribute, String> attributeIdCache = new ConcurrentHashMap<>();
    
    // Private constructor to prevent instantiation
    private AttributeUtils() {
        throw new UnsupportedOperationException("Utility class");
    }
    
    /^*
     * Gets the string ID for an EntityAttribute (e.g., "minecraft:generic.attack_damage").
     * Uses shared cache to avoid repeated registry lookups.
     * Returns null if attribute is not registered.
     * 
     * This method is called frequently in mixins, so caching is critical for performance.
     * 
     * @param attribute The attribute to get the ID for
     * @return The string ID of the attribute, or null if not registered
     ^/
    public static String getAttributeId(Attribute attribute) {
        if (attribute == null) {
            return null;
        }
        
        return attributeIdCache.computeIfAbsent(attribute, attr -> {
            ResourceLocation id = BuiltInRegistries.ATTRIBUTE.getKey(attr);
            return id != null ? id.toString() : null;
        });
    }
    
    /^*
     * Gets EntityAttribute by its string ID (e.g., "minecraft:generic.attack_damage").
     * Returns null if attribute doesn't exist or ID is invalid.
     * 
     * @param attributeId The string ID of the attribute
     * @return The EntityAttribute, or null if not found
     ^/
    public static Attribute getAttributeByName(String attributeId) {
        if (attributeId == null || attributeId.isEmpty()) {
            return null;
        }
        
        // tryParse returns null instead of throwing, so an invalid id is parsed once and remembered
        ResourceLocation location = identifierCache
            .computeIfAbsent(attributeId, id -> Optional.ofNullable(ResourceLocation.tryParse(id)))
            .orElse(null);
        if (location == null) {
            return null;
        }

        try {
            return BuiltInRegistries.ATTRIBUTE.get(location);
        } catch (Exception e) {
            return null;
        }
    }
    
    /^*
     * Gets first available attribute from list (fallback logic).
     * Used for target attributes with comma-separated fallbacks.
     * 
     * Example: "primary:attribute, fallback:attribute"
     * Returns first attribute that exists in the registry.
     * 
     * NOTE: This method is called frequently, so callers should cache the result.
     * 
     * @param attributeIds List of attribute IDs to try
     * @return First available attribute, or null if none found
     ^/
    public static Attribute getFirstAvailableAttribute(List<String> attributeIds) {
        if (attributeIds == null || attributeIds.isEmpty()) {
            return null;
        }
        
        for (String attributeId : attributeIds) {
            Attribute attribute = getAttributeByName(attributeId);
            if (attribute != null) {
                return attribute;
            }
        }
        
        return null;
    }
    
    /^*
     * The amount of a source modifier converted for its target: an ADDITION amount is divided by the
     * mapping's conversion equivalence; multiplier amounts are kept as they are.
     ^/
    public static double convertAmount(AttributeModifier.Operation operation, double amount, AttributeMappingEntry mapping) {
        return operation == AttributeModifier.Operation.ADDITION ? amount / mapping.getConversionEquivalence() : amount;
    }

    /^*
     * The operation of a source modifier converted for its target: only ADDITION changes, according to the
     * mapping's operation conversion type.
     ^/
    public static AttributeModifier.Operation convertOperation(AttributeModifier.Operation operation, AttributeMappingEntry mapping) {
        if (operation != AttributeModifier.Operation.ADDITION) {
            return operation;
        }
        switch (mapping.getOperationConversionType()) {
            case ADDITION_TO_MULTIPLY_BASE:
                return AttributeModifier.Operation.MULTIPLY_BASE;
            case ADDITION_TO_MULTIPLY_TOTAL:
                return AttributeModifier.Operation.MULTIPLY_TOTAL;
            case DEFAULT:
            default:
                return operation;
        }
    }

    /^*
     * A copy of the modifier with its amount and operation converted for the mapping's target
     * ({@link #convertAmount}, {@link #convertOperation}); the UUID and name are kept.
     ^/
    public static AttributeModifier convertModifier(AttributeModifier modifier, AttributeMappingEntry mapping) {
        AttributeModifier.Operation op = modifier.getOperation();
        double value = convertAmount(op, modifier.getAmount(), mapping);
        op = convertOperation(op, mapping);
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

    /^*
     * Clears all caches. Called when config is reloaded.
     * This ensures that any changes to attribute registrations are picked up.
     ^/
    public static void clearCaches() {
        int idCacheSize = attributeIdCache.size();
        int identifierCacheSize = identifierCache.size();
        
        attributeIdCache.clear();
        identifierCache.clear();
        
        if (dev.utherhel.attributification.AttributificationLogger.isInfoEnabled()) {
            dev.utherhel.attributification.AttributificationLogger.info(
                "Cleared AttributeUtils caches (attributeId: " + idCacheSize +
                " entries, identifier: " + identifierCacheSize + " entries)"
            );
        }
    }
}
*///?}
