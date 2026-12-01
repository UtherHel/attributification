package dev.utherhel.attributification;

import dev.utherhel.attributification.config.AttributificationConfig;
import dev.utherhel.attributification.config.DefaultAttributificationConfig;
import dev.utherhel.attributification.util.AttributeUtils;

public final class Attributifaction {

    public static final String MOD_ID = "attributification";
    private static volatile AttributeUnifier attributeUnifier;
    private static volatile AttributificationConfig config;
    private static volatile boolean isFabric = false;

    /**
     * Incremented after every replacement of {@link #attributeUnifier}, once the new unifier is published.
     * Only written under {@link #RELOAD_LOCK}; read without locking.
     */
    private static volatile long attributeUnifierVersion = 0;

    /** Serializes init/reload: the server thread and the client thread can both reload in single player. */
    private static final Object RELOAD_LOCK = new Object();

    private Attributifaction() {
        // Private constructor to hide implicit one
    }

    /**
     * Initializes the mod with the platform-specific config.
     * Called by platform entry points.
     *
     * @param platformConfig the platform-specific config implementation
     */
    public static void init(AttributificationConfig platformConfig) {
        // Detect platform
        //? if fabric {
        isFabric = true;
        String platform = "Fabric";
        //?} else if forge {
        /*isFabric = false;
        String platform = "Forge";
        *///?} else {
        /*isFabric = false;
        String platform = "NeoForge";
        *///?}
        AttributificationLogger.info("Running on platform: " + platform);

        synchronized (RELOAD_LOCK) {
            // Use the provided platform config
            config = platformConfig;
            publishUnifier(new AttributeUnifier(platformConfig));
        }

        if (AttributificationLogger.isInfoEnabled()) {
            AttributificationLogger.info(
                "Loaded " + platformConfig.getMappings().size() + " attribute mappings"
            );
        }
    }

    /**
     * Initializes the mod with default config (fallback).
     * Platform entry points should prefer {@link #init(AttributificationConfig)}.
     */
    public static void init() {
        init(new DefaultAttributificationConfig());
    }

    /**
     * Reloads the AttributeUnifier with current config.
     * Called when datapacks or config are reloaded.
     */
    public static void reloadAttributeUnifier() {
        AttributificationConfig current;
        synchronized (RELOAD_LOCK) {
            current = config;
            // Recreate unifier with new config, publish it, then invalidate the caches
            publishUnifier(new AttributeUnifier(current));
        }

        if (AttributificationLogger.isInfoEnabled()) {
            AttributificationLogger.info(
                "Reloaded " + current.getMappings().size() + " attribute mappings (unifier version " +
                    attributeUnifierVersion + ")"
            );
        }
    }

    /**
     * Publishes the new unifier first, then bumps the version, then clears the caches: a reader on another
     * thread (the render thread in single player) that refills a cache after it was cleared already uses the
     * new unifier. Must be called under {@link #RELOAD_LOCK}.
     */
    private static void publishUnifier(AttributeUnifier unifier) {
        attributeUnifier = unifier;
        attributeUnifierVersion++;

        AttributeUtils.clearCaches();
    }

    /**
     * A monotonic counter, incremented on every replacement of the {@link AttributeUnifier} (init and each
     * reload), after the new unifier is visible through {@link #getAttributeUnifier()}.
     */
    public static long getAttributeUnifierVersion() {
        return attributeUnifierVersion;
    }

    public static AttributeUnifier getAttributeUnifier() {
        return attributeUnifier;
    }

    public static AttributificationConfig getConfig() {
        return config;
    }

    public static boolean isFabric() {
        return isFabric;
    }
}
