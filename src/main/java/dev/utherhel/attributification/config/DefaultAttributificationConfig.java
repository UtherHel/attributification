package dev.utherhel.attributification.config;

/**
 * Default implementation of {@link AttributificationConfig}.
 * <p>
 * Used as a bootstrap config before platform-specific configs are loaded,
 * or as a fallback if no platform config is available.
 * The log level is {@link LogLevel#WARNINGS}, the same default as the platform configs.
 */
public class DefaultAttributificationConfig implements AttributificationConfig {

    @Override
    public LogLevel getPlatformLogLevel() {
        return LogLevel.WARNINGS;
    }
}
