package dev.utherhel.attributification.fabric.config;

//? if fabric {
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.config.AttributificationConfig;
import dev.utherhel.attributification.config.LogLevel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Fabric-specific configuration that reads/writes {@code config/attributification.json}.
 * <p>
 * Only stores {@code debug.logLevel}. Attribute mappings are loaded from datapacks.
 * The file is read at startup and again on every datapack reload ({@code /reload}).
 */
public class AttributificationFabricConfig implements AttributificationConfig {

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("attributification.json");

    private LogLevel logLevel = LogLevel.WARNINGS;

    public AttributificationFabricConfig() {}

    /**
     * Loads the config from the JSON file, or creates defaults if the file doesn't exist.
     * A file that cannot be read keeps the level that is currently in use.
     */
    public void load() {
        if (Files.exists(CONFIG_PATH)) {
            try {
                String content = Files.readString(
                    CONFIG_PATH,
                    StandardCharsets.UTF_8
                );
                if (content.startsWith("\uFEFF")) {
                    content = content.substring(1);
                }
                JsonObject root = JsonParser.parseString(
                    content
                ).getAsJsonObject();
                // a level removed from the file goes back to the default
                this.logLevel = LogLevel.WARNINGS;
                if (root.has("debug")) {
                    JsonObject debug = root.getAsJsonObject("debug");
                    if (debug.has("logLevel")) {
                        String levelStr = debug.get("logLevel").getAsString();
                        try {
                            this.logLevel = LogLevel.valueOf(levelStr.trim().toUpperCase(java.util.Locale.ROOT));
                        } catch (IllegalArgumentException e) {
                            AttributificationLogger.warn(
                                "Unknown debug.logLevel '" +
                                    levelStr +
                                    "' in " + CONFIG_PATH + ": use NONE, ERRORS, WARNINGS or ALL. Using WARNINGS for now"
                            );
                            this.logLevel = LogLevel.WARNINGS;
                        }
                    }
                }
                AttributificationLogger.info(
                    "Loaded config from " + CONFIG_PATH
                );
            } catch (Exception e) {
                AttributificationLogger.error(
                    "Could not read the config " +
                        CONFIG_PATH +
                        " (" +
                        AttributificationLogger.reason(e) +
                        "): fix the JSON, or delete the file to recreate it"
                );
                AttributificationLogger.info("Keeping log level " + logLevel);
            }
        } else {
            AttributificationLogger.info(
                "No config file found at " + CONFIG_PATH + ", creating defaults"
            );
            save();
        }
    }

    /**
     * Saves the current config to the JSON file.
     */
    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject root = new JsonObject();
            JsonObject debug = new JsonObject();
            debug.addProperty("logLevel", logLevel.name());
            root.add("debug", debug);
            String json = GSON.toJson(root);
            Files.writeString(CONFIG_PATH, json, StandardCharsets.UTF_8);
            AttributificationLogger.info("Saved config to " + CONFIG_PATH);
        } catch (IOException e) {
            AttributificationLogger.error(
                "Could not save the config " +
                    CONFIG_PATH +
                    ": " +
                    AttributificationLogger.reason(e)
            );
        }
    }

    @Override
    public LogLevel getPlatformLogLevel() {
        return logLevel;
    }
}
//?}
