package dev.utherhel.attributification;

import dev.utherhel.attributification.config.AttributeMappingEntry;
import dev.utherhel.attributification.config.AttributificationConfig;
import java.util.HashMap;
import java.util.Map;

/**
 * Maps source → target. Wildcards and exclusions are already expanded by
 * {@code MappingCompiler}, so every source here is a concrete attribute ID.
 * Immutable after construction: a reload builds a new instance.
 */
public class AttributeUnifier {

    private final AttributificationConfig config;

    // Exact source → mapping
    private final Map<String, AttributeMappingEntry> sourceToMapping;

    public AttributeUnifier(AttributificationConfig config) {
        this.config = config;
        Map<String, AttributeMappingEntry> map = new HashMap<>();
        for (AttributeMappingEntry mapping : config.getMappings()) {
            for (String source : mapping.getSourcePatterns()) {
                map.put(source, mapping);
            }
        }
        this.sourceToMapping = Map.copyOf(map);
    }

    /**
     * Checks if an attribute ID should be unified.
     */
    public boolean shouldUnify(String attributeId) {
        return attributeId != null && sourceToMapping.containsKey(attributeId);
    }

    /**
     * Get mapping for a source attribute, or null if it is not a source.
     */
    public AttributeMappingEntry getMapping(String sourceAttribute) {
        return sourceAttribute != null ? sourceToMapping.get(sourceAttribute) : null;
    }

    public AttributificationConfig getConfig() {
        return config;
    }
}
