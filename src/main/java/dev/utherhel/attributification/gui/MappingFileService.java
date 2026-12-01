package dev.utherhel.attributification.gui;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.utherhel.attributification.AttributificationLogger;
import dev.utherhel.attributification.attribute.MappingLoader;
import dev.utherhel.attributification.config.LegacyMappingConverter;
import dev.utherhel.attributification.gui.network.JsonText;
import dev.utherhel.attributification.gui.network.MappingFileEntry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Server side of the mapping editor, shared by every loader: lists, reads, saves, deletes and
 * converts the mapping files of the world data pack {@code <world>/datapacks/attributification_gui/}.
 * <p>
 * The loader payload handlers check {@link dev.utherhel.attributification.gui.network.AdminGate}, call
 * one method here on the server thread and send the {@link Result} back to the player.
 * <ul>
 *   <li>Files are written exactly as received, after checking that they are strict JSON of the form
 *       {@code {"mappings": [ {...}, ... ]}} with bounded nesting and value count (re-printing a hostile
 *       file could make it many times larger).</li>
 *   <li>A file is at most {@link #MAX_FILE_BYTES}, the world pack at most {@link #MAX_PACK_FILES} files
 *       and {@link #MAX_PACK_BYTES} in all.</li>
 *   <li>Paths come from validated ids only and must stay inside the pack, symbolic links included.</li>
 *   <li>Writes are rate limited per player ({@link #tryAcquireWrite}) and the reloads they cause merge.</li>
 * </ul>
 */
public final class MappingFileService {

    public enum Status { OK, INVALID_NAME, TOO_LARGE, PACK_FULL, INVALID_JSON, NOT_FOUND, IO_ERROR, RATE_LIMITED }

    /**
     * @param messageKey translation key for the client, one of the {@code gui.attributification.mappings.result.*}
     *                   keys ({@code ""} for a read that succeeded)
     * @param fileId     the id the operation was about, {@code ""} when the id was invalid
     */
    public record Result(Status status, String messageKey, String fileId) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    /** {@link #read}: {@code content} is set only for {@link Status#OK}. */
    public record Read(Result result, String content) {
    }

    public static final String KEY_PREFIX = "gui.attributification.mappings.result.";
    public static final String KEY_SAVED = KEY_PREFIX + "saved";
    public static final String KEY_DELETED = KEY_PREFIX + "deleted";
    public static final String KEY_CONVERTED = KEY_PREFIX + "converted";
    public static final String KEY_INVALID_NAME = KEY_PREFIX + "invalid_name";
    public static final String KEY_TOO_LARGE = KEY_PREFIX + "too_large";
    public static final String KEY_PACK_FULL = KEY_PREFIX + "pack_full";
    public static final String KEY_INVALID_JSON = KEY_PREFIX + "invalid_json";
    public static final String KEY_NOT_FOUND = KEY_PREFIX + "not_found";
    public static final String KEY_IO_ERROR = KEY_PREFIX + "io_error";
    public static final String KEY_RATE_LIMITED = KEY_PREFIX + "rate_limited";
    public static final String KEY_NO_PERMISSION = KEY_PREFIX + "no_permission";
    public static final String KEY_RELOAD_REQUIRED = KEY_PREFIX + "reload_required";

    /**
     * Largest mapping file the editor reads or writes: the same limit as a save from the client. The loader
     * accepts larger files (up to 8 MB); the editor refuses to open those ({@link Status#TOO_LARGE}) rather
     * than showing them empty, since saving an empty editor would replace the file.
     */
    public static final int MAX_FILE_BYTES = JsonText.MAX_INFLATED_TO_SERVER;
    public static final int MAX_PACK_FILES = 256;
    public static final long MAX_PACK_BYTES = 16L * 1024 * 1024;
    /** At most this many entries go into the file list (the packet refuses longer lists). */
    public static final int MAX_LISTED_FILES = 10000;
    private static final int MAX_JSON_DEPTH = 16;
    private static final int MAX_JSON_VALUES = 100000;

    /** Folder of the world data pack inside {@code <world>/datapacks/}; its pack id is {@code file/<folder>}. */
    public static final String PACK_FOLDER = "attributification_gui";
    private static final String PACK_ID = "file/" + PACK_FOLDER;
    /** What the editor shows for a file that does not exist yet. */
    public static final String EMPTY_FILE = "{\n  \"mappings\": []\n}";
    private static final String LEGACY_OUTPUT = "legacy_converted";

    // Writes per player: at most WRITE_LIMIT in WRITE_WINDOW_MS
    private static final int WRITE_LIMIT = 10;
    private static final long WRITE_WINDOW_MS = 10000;
    private static final Map<UUID, long[]> WRITES = new ConcurrentHashMap<>();

    // Reloads of the mappings: at most one per RELOAD_COOLDOWN_MS, requests in between merge into one
    private static final long RELOAD_COOLDOWN_MS = 2000;
    private static final AtomicBoolean RELOAD_SCHEDULED = new AtomicBoolean();
    private static final AtomicBoolean PACK_RELOAD_RUNNING = new AtomicBoolean();
    private static volatile boolean reloadAfterPackReload;
    /** A save needed a full datapack reload while one was running: run another one after it. */
    private static volatile boolean packReloadAfterPackReload;
    private static volatile long lastReloadMs;

    private MappingFileService() {}

    // ── List and read ──────────────────────────────────────────────────────

    /** The world pack's files (editable) and the other datapacks' files (read-only), sorted by id. */
    public static List<MappingFileEntry> listFiles(MinecraftServer server) {
        Map<String, MappingFileEntry> byId = new LinkedHashMap<>();
        for (String id : listWorldFileIds(server)) {
            byId.put(id, new MappingFileEntry(id, true));
        }
        ResourceManager resources = server.getResourceManager();
        if (resources != null) {
            Map<ResourceLocation, Resource> found = resources.listResources(
                MappingFileNames.MAPPINGS_DIR,
                location -> location.getPath().endsWith(MappingFileNames.EXTENSION)
            );
            for (ResourceLocation location : found.keySet()) {
                String id = MappingFileNames.id(
                    location.getNamespace(),
                    location.getPath().substring(MappingFileNames.MAPPINGS_DIR.length() + 1)
                );
                // Files in sub-folders load, but the editor cannot address them (toValidId refuses nesting)
                if (MappingFileNames.isValidId(id)) {
                    byId.putIfAbsent(id, new MappingFileEntry(id, false));
                }
            }
        }
        List<MappingFileEntry> files = new ArrayList<>(byId.values());
        files.sort((a, b) -> a.fileName().compareTo(b.fileName()));
        return files.size() > MAX_LISTED_FILES ? new ArrayList<>(files.subList(0, MAX_LISTED_FILES)) : files;
    }

    /**
     * Content of a file, the world pack's copy first, or why it cannot be read. Only {@link Status#NOT_FOUND}
     * may open as an empty file: a file that is too large or unreadable must not be shown empty.
     */
    public static Read read(MinecraftServer server, String fileId) {
        String id = MappingFileNames.toValidId(fileId);
        if (id == null) {
            logRejected(fileId);
            return new Read(fail(Status.INVALID_NAME, ""), null);
        }
        try {
            Path file = worldFilePath(server, id);
            if (Files.isRegularFile(file)) {
                if (!insideWorldPack(server, file)) {
                    return new Read(fail(Status.IO_ERROR, id), null);
                }
                if (Files.size(file) > MAX_FILE_BYTES) {
                    return new Read(fail(Status.TOO_LARGE, id), null);
                }
                try (InputStream in = Files.newInputStream(file)) {
                    return readResult(id, readLimited(in));
                }
            }
            ResourceManager resources = server.getResourceManager();
            ResourceLocation location = ResourceLocation.tryBuild(
                MappingFileNames.namespaceOf(id),
                MappingFileNames.MAPPINGS_DIR + "/" + MappingFileNames.fileNameOf(id)
            );
            Resource resource = resources == null || location == null ? null : resources.getResource(location).orElse(null);
            if (resource == null) {
                return new Read(fail(Status.NOT_FOUND, id), null);
            }
            try (InputStream in = resource.open()) {
                return readResult(id, readLimited(in));
            }
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.warn("Could not read mapping file " + id + " for the editor: " + AttributificationLogger.reason(e));
            return new Read(fail(Status.IO_ERROR, id), null);
        }
    }

    private static Read readResult(String id, String content) {
        return content == null ? new Read(fail(Status.TOO_LARGE, id), null) : new Read(ok(id, ""), content);
    }

    // ── Write ──────────────────────────────────────────────────────────────

    /** A save as the client sent it: deflated JSON, inflated here up to {@link #MAX_FILE_BYTES}. */
    public static Result saveCompressed(MinecraftServer server, String fileId, byte[] compressedJson) {
        String id = MappingFileNames.toValidId(fileId);
        if (id == null) {
            logRejected(fileId);
            return fail(Status.INVALID_NAME, "");
        }
        String json;
        try {
            json = JsonText.inflate(compressedJson, MAX_FILE_BYTES);
        } catch (JsonText.TooLargeException e) {
            return fail(Status.TOO_LARGE, id);
        } catch (IllegalArgumentException e) {
            return fail(Status.INVALID_JSON, id);
        }
        return save(server, id, json);
    }

    public static Result save(MinecraftServer server, String fileId, String json) {
        String id = MappingFileNames.toValidId(fileId);
        if (id == null) {
            logRejected(fileId);
            return fail(Status.INVALID_NAME, "");
        }
        if (json == null) {
            return fail(Status.INVALID_JSON, id);
        }
        if (json.length() > MAX_FILE_BYTES) {
            return fail(Status.TOO_LARGE, id);
        }
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FILE_BYTES) {
            return fail(Status.TOO_LARGE, id);
        }
        if (!isMappingFileJson(json)) {
            return fail(Status.INVALID_JSON, id);
        }
        Path file = worldFilePath(server, id);
        boolean newNamespace = isNewNamespace(server, id);
        try {
            if (!fitsIntoPack(server, file, bytes.length)) {
                return fail(Status.PACK_FULL, id);
            }
            ensureWorldDatapackMeta(server);
            if (!insideWorldPack(server, file.getParent())) {
                return fail(Status.IO_ERROR, id);
            }
            Files.createDirectories(file.getParent());
            if (!insideWorldPack(server, file.getParent()) || Files.isSymbolicLink(file)) {
                return fail(Status.IO_ERROR, id);
            }
            Files.write(file, bytes);
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.error("Could not save mapping file " + id + " to the world data pack (" + AttributificationLogger.reason(e) + "): check that the world folder is writable");
            return fail(Status.IO_ERROR, id);
        }
        AttributificationLogger.info("Saved mapping file " + id + " to the world data pack");
        return applyChanges(server, newNamespace) ? ok(id, KEY_SAVED) : ok(id, KEY_RELOAD_REQUIRED);
    }

    public static Result delete(MinecraftServer server, String fileId) {
        String id = MappingFileNames.toValidId(fileId);
        if (id == null) {
            logRejected(fileId);
            return fail(Status.INVALID_NAME, "");
        }
        Path file = worldFilePath(server, id);
        try {
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                return fail(Status.NOT_FOUND, id);
            }
            if (!insideWorldPack(server, file.getParent())) {
                return fail(Status.IO_ERROR, id);
            }
            Files.delete(file); // a symbolic link itself goes, never its target
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.error("Could not delete mapping file " + id + " from the world data pack (" + AttributificationLogger.reason(e) + "): check that the world folder is writable");
            return fail(Status.IO_ERROR, id);
        }
        AttributificationLogger.info("Deleted mapping file " + id + " from the world data pack");
        return applyChanges(server, false) ? ok(id, KEY_DELETED) : ok(id, KEY_RELOAD_REQUIRED);
    }

    /**
     * Converts the Fzzy Config mappings of {@code configDir} into {@code attributification/legacy_converted.json}
     * of the world pack. An existing file of that name is extended by {@link LegacyMappingConverter#convertAndSave}:
     * mappings already in it are not added twice, nothing is overwritten.
     */
    public static Result convertLegacy(MinecraftServer server, Path configDir) {
        if (countLegacy(configDir) <= 0) {
            return fail(Status.NOT_FOUND, "");
        }
        String id = MappingFileNames.defaultId(LEGACY_OUTPUT + MappingFileNames.EXTENSION);
        Path file = worldFilePath(server, id);
        boolean newNamespace = isNewNamespace(server, id);
        int count;
        try {
            if (Files.isSymbolicLink(file)) {
                return fail(Status.IO_ERROR, id);
            }
            if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS) && listWorldFileIds(server).size() >= MAX_PACK_FILES) {
                return fail(Status.PACK_FULL, id);
            }
            ensureWorldDatapackMeta(server);
            if (!insideWorldPack(server, file.getParent())) {
                return fail(Status.IO_ERROR, id);
            }
            Files.createDirectories(file.getParent());
            if (!insideWorldPack(server, file.getParent())) {
                return fail(Status.IO_ERROR, id);
            }
            count = LegacyMappingConverter.convertAndSave(configDir, file);
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.warn("Could not prepare the world data pack for the converted legacy mappings (" + AttributificationLogger.reason(e) + "): check that the world folder is writable");
            return fail(Status.IO_ERROR, id);
        }
        if (count <= 0) {
            // convertAndSave logged why; the legacy file stays where it was
            return fail(Status.IO_ERROR, id);
        }
        AttributificationLogger.info(id + " now holds " + count + " converted legacy mappings");
        return applyChanges(server, newNamespace) ? ok(id, KEY_CONVERTED) : ok(id, KEY_RELOAD_REQUIRED);
    }

    public static int countLegacy(Path configDir) {
        return Math.max(0, LegacyMappingConverter.countLegacyMappings(configDir));
    }

    /** Whether {@code player} may write now: at most {@value #WRITE_LIMIT} writes in {@value #WRITE_WINDOW_MS} ms. */
    public static boolean tryAcquireWrite(ServerPlayer player) {
        if (player == null) return false;
        long now = System.currentTimeMillis();
        if (WRITES.size() > 256) {
            WRITES.values().removeIf(window -> now - window[0] > WRITE_WINDOW_MS);
        }
        long[] window = WRITES.computeIfAbsent(player.getUUID(), uuid -> new long[] {now, 0});
        synchronized (window) {
            if (now - window[0] > WRITE_WINDOW_MS) {
                window[0] = now;
                window[1] = 0;
            }
            if (window[1] >= WRITE_LIMIT) {
                return false;
            }
            window[1]++;
            return true;
        }
    }

    // ── Results ────────────────────────────────────────────────────────────

    public static Result ok(String fileId, String messageKey) {
        return new Result(Status.OK, messageKey, fileId == null ? "" : fileId);
    }

    public static Result fail(Status status, String fileId) {
        return new Result(status, keyOf(status), fileId == null ? "" : fileId);
    }

    /** The message of a failure; for {@link Status#OK} the caller picks the key (saved, deleted, ...). */
    public static String keyOf(Status status) {
        return switch (status) {
            case OK -> "";
            case INVALID_NAME -> KEY_INVALID_NAME;
            case TOO_LARGE -> KEY_TOO_LARGE;
            case PACK_FULL -> KEY_PACK_FULL;
            case INVALID_JSON -> KEY_INVALID_JSON;
            case NOT_FOUND -> KEY_NOT_FOUND;
            case IO_ERROR -> KEY_IO_ERROR;
            case RATE_LIMITED -> KEY_RATE_LIMITED;
        };
    }

    // ── Applying changes ───────────────────────────────────────────────────

    /**
     * Makes the server use the changed files. The datapacks are reloaded the way {@code /reload} does when
     * the world pack is not enabled yet (just created, or never enabled by an older version), enabling it,
     * or when the change gave the pack a namespace it did not have: the server's resources only look into
     * the namespaces each pack had when they were loaded, so a file there would not be found. Otherwise
     * only the mappings reload.
     *
     * @param newNamespace the change created the pack's {@code data/<namespace>/} folder
     * @return false when the change cannot take effect without {@code /reload} or a restart
     */
    private static boolean applyChanges(MinecraftServer server, boolean newNamespace) {
        PackRepository packs = server.getPackRepository();
        boolean enabled = packs.getSelectedIds().contains(PACK_ID);
        if (enabled && !newNamespace) {
            requestMappingsReload(server);
            return true;
        }
        if (!PACK_RELOAD_RUNNING.compareAndSet(false, true)) {
            // The running reload may have listed the pack's namespaces before this change
            packReloadAfterPackReload = true;
            return true;
        }
        try {
            packs.reload();
            if (!packs.getAvailableIds().contains(PACK_ID)) {
                PACK_RELOAD_RUNNING.set(false);
                AttributificationLogger.warn("The world data pack " + PACK_ID + " was not found after the change, so it is not applied yet: run /reload");
                return false;
            }
            Collection<String> selected = new ArrayList<>(packs.getSelectedIds());
            if (!selected.contains(PACK_ID)) selected.add(PACK_ID);
            AttributificationLogger.info(enabled
                ? "The world data pack " + PACK_ID + " has a new namespace: reloading data packs"
                : "Enabling the world data pack " + PACK_ID + " and reloading data packs");
            lastReloadMs = System.currentTimeMillis();
            server.reloadResources(selected).whenComplete((done, error) -> {
                PACK_RELOAD_RUNNING.set(false);
                if (error != null) {
                    AttributificationLogger.warn("Reloading the data packs failed (" + AttributificationLogger.reason(error) + "): the change is not applied yet, run /reload");
                }
                if (packReloadAfterPackReload) {
                    // One more full reload (it also reloads the mappings); only a save made during it
                    // sets the flag again, so this does not repeat by itself
                    packReloadAfterPackReload = false;
                    reloadAfterPackReload = false;
                    if (server.isRunning()) server.execute(() -> applyChanges(server, true));
                } else if (reloadAfterPackReload) {
                    reloadAfterPackReload = false;
                    if (server.isRunning()) server.execute(() -> requestMappingsReload(server));
                }
            });
            return true;
        } catch (RuntimeException e) {
            PACK_RELOAD_RUNNING.set(false);
            AttributificationLogger.warn("Could not enable the world data pack " + PACK_ID + " (" + AttributificationLogger.reason(e) + "): run /datapack enable \"" + PACK_ID + "\"");
            return false;
        }
    }

    /** Reloads the mappings now, or once when the cooldown ends if a reload just ran (requests in between merge). */
    private static void requestMappingsReload(MinecraftServer server) {
        if (PACK_RELOAD_RUNNING.get()) {
            reloadAfterPackReload = true; // the running datapack reload may have read the folder before this change
            return;
        }
        long wait = lastReloadMs + RELOAD_COOLDOWN_MS - System.currentTimeMillis();
        if (wait <= 0 && !RELOAD_SCHEDULED.get()) {
            reloadMappingsNow(server);
            return;
        }
        if (!RELOAD_SCHEDULED.compareAndSet(false, true)) {
            return; // a reload is already scheduled and will see this change too
        }
        CompletableFuture.delayedExecutor(Math.max(wait, 1), TimeUnit.MILLISECONDS).execute(() -> {
            if (!server.isRunning()) {
                RELOAD_SCHEDULED.set(false);
                return;
            }
            server.execute(() -> {
                RELOAD_SCHEDULED.set(false);
                if (server.isRunning()) reloadMappingsNow(server);
            });
        });
    }

    /**
     * Forgets the reload and write-limit state of a server that has stopped: in single player the next world
     * runs on a new server, and a reload left marked as running would never be requested again.
     */
    public static void onServerStopped() {
        RELOAD_SCHEDULED.set(false);
        PACK_RELOAD_RUNNING.set(false);
        reloadAfterPackReload = false;
        packReloadAfterPackReload = false;
        lastReloadMs = 0;
        WRITES.clear();
    }

    private static void reloadMappingsNow(MinecraftServer server) {
        lastReloadMs = System.currentTimeMillis();
        ResourceManager resources = server.getResourceManager();
        if (resources != null) {
            MappingLoader.load(resources);
        }
    }

    // ── World datapack ─────────────────────────────────────────────────────

    /** {@code <world>/datapacks/attributification_gui/}. */
    public static Path worldDatapackRoot(MinecraftServer server) {
        return server
            .getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
            .resolve("datapacks")
            .resolve(PACK_FOLDER);
    }

    /**
     * Path of a validated id inside the world pack. Writing under the id's own namespace is what makes an
     * override work: the world pack loads after the mods' datapacks and shadows the same resource.
     */
    public static Path worldFilePath(MinecraftServer server, String id) {
        return worldDatapackRoot(server)
            .resolve("data")
            .resolve(MappingFileNames.namespaceOf(id))
            .resolve(MappingFileNames.MAPPINGS_DIR)
            .resolve(MappingFileNames.fileNameOf(id));
    }

    /** Ids of the mapping files right in a mappings folder of the world pack (no sub-folders, no links). */
    public static List<String> listWorldFileIds(MinecraftServer server) {
        Path dataDir = worldDatapackRoot(server).resolve("data");
        if (!Files.isDirectory(dataDir)) return List.of();
        List<String> ids = new ArrayList<>();
        try (var namespaces = Files.list(dataDir)) {
            for (Path nsDir : namespaces.toList()) {
                String namespace = nsDir.getFileName().toString();
                if (!MappingFileNames.isValidNamespace(namespace) || !Files.isDirectory(nsDir, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                Path mappingsDir = nsDir.resolve(MappingFileNames.MAPPINGS_DIR);
                if (!Files.isDirectory(mappingsDir)) continue;
                try (var files = Files.list(mappingsDir)) {
                    for (Path file : files.toList()) {
                        String name = file.getFileName().toString();
                        if (MappingFileNames.isValidFileName(name) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                            ids.add(MappingFileNames.id(namespace, name));
                            if (ids.size() >= MAX_LISTED_FILES) return ids;
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            AttributificationLogger.warn("Could not list the mapping files of the world data pack: " + AttributificationLogger.reason(e));
        }
        return ids;
    }

    /**
     * Makes {@code pack.mcmeta} of the world pack fit the running game ({@link DatapackMeta#ensure}): without it
     * the folder is not a datapack and nothing the editor saves would load, and an outdated {@code pack_format}
     * (the world was opened in another Minecraft version) is updated.
     */
    public static void ensureWorldDatapackMeta(MinecraftServer server) throws IOException {
        DatapackMeta.ensure(worldDatapackRoot(server), "Attributification GUI mappings");
    }

    /** Whether the world pack has no {@code data/<namespace>/} folder for {@code id} yet. */
    private static boolean isNewNamespace(MinecraftServer server, String id) {
        return !Files.isDirectory(worldDatapackRoot(server).resolve("data").resolve(MappingFileNames.namespaceOf(id)));
    }

    /** Whether {@code path} (or its nearest existing parent) really is inside the world pack, links resolved. */
    private static boolean insideWorldPack(MinecraftServer server, Path path) throws IOException {
        Path root = worldDatapackRoot(server);
        if (!Files.isDirectory(root)) return false;
        Path realRoot = root.toRealPath();
        Path existing = path;
        while (existing != null && !Files.exists(existing)) {
            existing = existing.getParent();
        }
        if (existing == null || !existing.toRealPath().startsWith(realRoot)) {
            AttributificationLogger.warn("Refusing to change " + MappingFileNames.forLog(String.valueOf(root.relativize(path)))
                + ": the path leads outside the world data pack (through a link)");
            return false;
        }
        return true;
    }

    /** Whether the pack stays within {@link #MAX_PACK_FILES} and {@link #MAX_PACK_BYTES} with {@code file} at {@code newSize}. */
    private static boolean fitsIntoPack(MinecraftServer server, Path file, long newSize) throws IOException {
        List<String> ids = listWorldFileIds(server);
        long total = newSize;
        boolean replaces = false;
        for (String other : ids) {
            Path path = worldFilePath(server, other);
            if (path.equals(file)) {
                replaces = true;
            } else {
                total += Files.size(path);
            }
        }
        int count = ids.size() + (replaces ? 0 : 1);
        return count <= MAX_PACK_FILES && total <= MAX_PACK_BYTES;
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    /** Reads at most {@link #MAX_FILE_BYTES} bytes as UTF-8; null when the stream holds more. */
    private static String readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int total = 0;
        for (int n; (n = in.read(chunk)) > 0; ) {
            total += n;
            if (total > MAX_FILE_BYTES) return null;
            out.write(chunk, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    /**
     * Whether {@code json} is one strict JSON object whose {@code "mappings"} is an array of objects, nested at
     * most {@value #MAX_JSON_DEPTH} deep with at most {@value #MAX_JSON_VALUES} values. Walks the tokens
     * without building a tree, so a hostile file costs no more than its length.
     */
    static boolean isMappingFileJson(String json) {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return false;
            int depth = 0; // 1: in the root object, 2: in a value of the root (the mappings array), 3: in a mapping
            int values = 0;
            boolean sawMappings = false;
            boolean inMappings = false;
            String rootName = null;
            while (true) {
                JsonToken token = reader.peek();
                if (token == JsonToken.END_DOCUMENT) return false;
                if (token != JsonToken.NAME && ++values > MAX_JSON_VALUES) return false;
                boolean mappingsLevel = inMappings && depth == 2;
                switch (token) {
                    case BEGIN_OBJECT -> {
                        if (++depth > MAX_JSON_DEPTH) return false;
                        reader.beginObject();
                    }
                    case BEGIN_ARRAY -> {
                        if (mappingsLevel) return false; // every mapping is an object
                        if (depth == 1 && "mappings".equals(rootName)) {
                            if (sawMappings) return false;
                            sawMappings = true;
                            inMappings = true;
                        }
                        if (++depth > MAX_JSON_DEPTH) return false;
                        reader.beginArray();
                    }
                    case END_OBJECT -> {
                        depth--;
                        reader.endObject();
                    }
                    case END_ARRAY -> {
                        if (mappingsLevel) inMappings = false;
                        depth--;
                        reader.endArray();
                    }
                    case NAME -> {
                        String name = reader.nextName();
                        if (depth == 1) {
                            rootName = name;
                            if ("mappings".equals(name) && reader.peek() != JsonToken.BEGIN_ARRAY) return false;
                        }
                    }
                    default -> {
                        if (mappingsLevel) return false;
                        reader.skipValue();
                    }
                }
                if (depth == 0) {
                    return sawMappings && reader.peek() == JsonToken.END_DOCUMENT;
                }
            }
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static void logRejected(String fileId) {
        AttributificationLogger.warn("Rejected a mapping editor request for the file '" + MappingFileNames.forLog(fileId) + "': expected namespace/name.json with a-z, 0-9, _ and - only");
    }
}
