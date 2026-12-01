package dev.utherhel.attributification.gui;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.utherhel.attributification.AttributificationLogger;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.server.packs.PackType;

/** The {@code pack} object of {@code pack.mcmeta} for the world datapack the editor writes into. */
public final class DatapackMeta {

    /** The {@code pack} keys that declare which game versions the pack is made for. */
    private static final List<String> FORMAT_KEYS = List.of(
        "pack_format", "supported_formats", "min_format", "max_format"
    );

    private DatapackMeta() {}

    public static JsonObject worldPack(String description) {
        JsonObject pack = new JsonObject();
        pack.addProperty("description", description);
        //? if >=1.21.9 {
        /*// 1.21.9+ packs declare a supported range instead of a single pack_format
        int major = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA).major();
        pack.addProperty("min_format", major);
        pack.addProperty("max_format", major);
        *///?} else if >=1.21.6 {
        /*pack.addProperty("pack_format", SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA));
        *///?} else {
        pack.addProperty("pack_format", SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA));
        //?}
        return pack;
    }

    /**
     * Makes {@code <datapackRoot>/pack.mcmeta} fit the running game: writes it when it is missing
     * or unreadable, and rewrites only its format keys ({@code pack_format}, {@code supported_formats},
     * {@code min_format}, {@code max_format}) when they are not the ones this game version writes,
     * e.g. after the world was opened in a newer Minecraft. The existing description and any other
     * keys ({@code filter}, {@code overlays}, ...) are kept.
     *
     * @param datapackRoot       the world datapack folder
     * @param defaultDescription the description for a new file
     * @return {@code true} if the file was written
     * @throws IOException if the file could not be written
     */
    public static boolean ensure(Path datapackRoot, String defaultDescription) throws IOException {
        Path meta = datapackRoot.resolve("pack.mcmeta");
        JsonObject root = null;
        if (Files.isRegularFile(meta)) {
            try {
                String content = Files.readString(meta, StandardCharsets.UTF_8);
                if (content.startsWith("\uFEFF")) content = content.substring(1);
                JsonElement parsed = JsonParser.parseString(content);
                if (parsed != null && parsed.isJsonObject()) root = parsed.getAsJsonObject();
            } catch (IOException | RuntimeException e) {
                AttributificationLogger.warn("Rewriting unreadable " + meta + ": " + e);
            }
        }

        JsonObject wanted = worldPack(defaultDescription);
        JsonObject pack = root != null && root.has("pack") && root.get("pack").isJsonObject()
            ? root.getAsJsonObject("pack")
            : null;
        if (pack != null && formatsMatch(pack, wanted)) return false;

        if (root == null) root = new JsonObject();
        if (pack == null) {
            pack = new JsonObject();
            root.add("pack", pack);
        }
        if (!pack.has("description")) pack.add("description", wanted.get("description"));
        for (String key : FORMAT_KEYS) {
            pack.remove(key);
            if (wanted.has(key)) pack.add(key, wanted.get(key));
        }

        Files.createDirectories(datapackRoot);
        Files.writeString(meta, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
        return true;
    }

    private static boolean formatsMatch(JsonObject pack, JsonObject wanted) {
        for (String key : FORMAT_KEYS) {
            if (!Objects.equals(pack.get(key), wanted.get(key))) return false;
        }
        return true;
    }
}
