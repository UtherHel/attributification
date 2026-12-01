package dev.utherhel.attributification.client.gui;

//? if >=1.20.5 {
import com.google.gson.JsonObject;
import dev.utherhel.attributification.gui.MappingFileNames;
import dev.utherhel.attributification.gui.network.MappingFileEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
//? if fabric {
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
//?}
import net.minecraft.ChatFormatting;
//? if >=1.21.11 {
/*import net.minecraft.util.Util;
*///?} else {
import net.minecraft.Util;
//?}
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import dev.utherhel.attributification.client.gui.compat.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Root screen of the mappings GUI: browses the mapping datapack files that the
 * server reported and opens {@link MappingEditorScreen} for one of them.
 * <p>
 * Layout follows the vanilla three-part convention (header / scrolling body /
 * footer) so nothing is ever drawn on top of a widget, and all networking for
 * the whole GUI is funnelled through the static {@code deliver*} methods.
 * Results of save / delete / convert / read come back from the server through
 * {@link #deliverOpResult}; nothing is reported as done before that.
 */
//? if fabric {
@Environment(EnvType.CLIENT)
//?}
public class MappingsScreen extends CompatScreen {

    // ── Platform bridge ───────────────────────────────────────────────────

    public interface Callbacks {
        void requestFiles();
        void requestFileContent(String fileName);
        void saveFile(String fileName, String jsonContent);
        void deleteFile(String fileName);
        void requestAttributesList();
        void convertLegacyMappings();
    }

    /** Replaced by each loader's client setup; no-op until then. */
    public static Callbacks callbacks = new Callbacks() {
        @Override
        public void requestFiles() {}

        @Override
        public void requestFileContent(String fileName) {}

        @Override
        public void saveFile(String fileName, String jsonContent) {}

        @Override
        public void deleteFile(String fileName) {}

        @Override
        public void requestAttributesList() {}

        @Override
        public void convertLegacyMappings() {}
    };

    // ── Shared client state ───────────────────────────────────────────────

    /** How long the GUI waits for the server to answer a request: 10 seconds. */
    static final int RESPONSE_TIMEOUT_TICKS = 200;

    private static final String RESULT_PREFIX = "gui.attributification.mappings.result.";

    /**
     * Attribute IDs from the server. Cached statically so the search popup
     * works no matter which sub-screen is open when the packet arrives.
     */
    private static List<String> attributeCache = List.of();
    private static Set<String> attributeSet = Set.of();
    /** Bumped whenever the attribute list changes, so open screens notice a late one. */
    private static int attributesVersion;

    private static int legacyMappingsCount;

    /** File whose content was requested and not answered yet; {@code null} when nothing is loading. */
    private static String pendingOpenId;
    private static int pendingOpenTicks;
    /** Ticks left to wait for the answer to Convert; 0 when no conversion is pending. */
    private static int convertTicks;
    /** The editor whose save is waiting for the server's answer. */
    private static MappingEditorScreen savingEditor;

    /** Root screen of the current GUI session: gets results while a sub-screen is open. */
    private static MappingsScreen root;

    static List<String> attributes() {
        return attributeCache;
    }

    static Set<String> knownAttributes() {
        return attributeSet;
    }

    static int attributesVersion() {
        return attributesVersion;
    }

    static void requestAttributesIfMissing() {
        if (attributeCache.isEmpty()) callbacks.requestAttributesList();
    }

    /** Called by the editor when it sends a save, so the answer can be routed back to it. */
    static void beginSave(MappingEditorScreen editor) {
        savingEditor = editor;
    }

    /** Called by the editor when it stops waiting (timeout). */
    static void endSave(MappingEditorScreen editor) {
        if (savingEditor == editor) savingEditor = null;
    }

    /**
     * Forgets everything cached for the current server: attribute list, legacy
     * count and requests still waiting for an answer. Called on disconnect.
     */
    public static void resetClientState() {
        attributeCache = List.of();
        attributeSet = Set.of();
        attributesVersion++;
        legacyMappingsCount = 0;
        pendingOpenId = null;
        pendingOpenTicks = 0;
        convertTicks = 0;
        savingEditor = null;
        root = null;
    }

    // ── Static delivery (called from the loader payload handlers) ─────────

    public static void deliverOpen() {
        Screen screen = current();
        if (screen instanceof MappingsScreen open) {
            open.refreshFiles();
            return;
        }
        // Reopening must not throw away an edit in progress.
        if (hasUnsavedWork(screen)) {
            if (root != null) root.refreshFiles();
            return;
        }
        ClientScreens.open(new MappingsScreen());
    }

    public static void deliverFilesList(List<MappingFileEntry> files) {
        MappingsScreen target = target();
        if (target != null) target.onFilesList(files);
    }

    public static void deliverFileContent(String fileName, String json) {
        // Only the answer to the file that is loading: a late answer for an
        // earlier click must not open a different file.
        if (pendingOpenId == null || !pendingOpenId.equals(fileName)) return;
        pendingOpenId = null;
        if (current() instanceof MappingsScreen screen) {
            screen.onFileContent(fileName, json);
        } else if (root != null) {
            root.refreshButtons();
        }
    }

    public static void deliverAttributes(List<String> attributes) {
        attributeCache = List.copyOf(attributes);
        attributeSet = Set.copyOf(attributes);
        attributesVersion++;
    }

    public static void deliverLegacyCount(int count) {
        legacyMappingsCount = Math.max(0, count);
        convertTicks = 0;
        MappingsScreen target = target();
        if (target != null) {
            target.refreshButtons();
            if (count > 0) {
                target.setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.status.legacy_found",
                        count
                    )
                );
            }
        }
    }

    /**
     * The server's answer to a request.
     *
     * @param op         {@code save}, {@code delete}, {@code convert} or {@code read}
     * @param fileId     the file the request was about ({@code null} for convert)
     * @param ok         whether it succeeded
     * @param messageKey translation key of the message, or its last part after
     *                   {@code gui.attributification.mappings.result.}; may be empty
     */
    public static void deliverOpResult(
        String op,
        String fileId,
        boolean ok,
        String messageKey
    ) {
        String key = resultKey(op, ok, messageKey);
        Component message = resultMessage(key, fileId, ok);
        MappingsScreen target = target();
        switch (op == null ? "" : op) {
            case "save" -> {
                MappingEditorScreen editor = savingEditor;
                if (editor != null && editor.isFor(fileId)) {
                    savingEditor = null;
                    editor.onSaveResult(ok, key, message);
                } else if (target != null) {
                    target.setStatus(message);
                }
                if (ok && target != null) target.refreshFiles();
            }
            case "delete" -> {
                if (target != null) {
                    target.setStatus(message);
                    target.refreshFiles();
                }
            }
            case "convert" -> {
                convertTicks = 0;
                int converted = legacyMappingsCount;
                if (ok) {
                    legacyMappingsCount = 0;
                    if (key.equals(RESULT_PREFIX + "converted")) {
                        message = Component.translatable(
                            "gui.attributification.mappings.status.legacy_converted",
                            converted
                        ).withStyle(ChatFormatting.GREEN);
                    }
                }
                if (target != null) {
                    target.setStatus(message);
                    target.refreshButtons();
                    if (ok) target.refreshFiles();
                }
            }
            case "read" -> {
                // Success arrives as the file content itself.
                if (ok) return;
                if (pendingOpenId != null && (fileId == null || pendingOpenId.equals(fileId))) {
                    pendingOpenId = null;
                }
                if (target != null) {
                    target.setStatus(message);
                    target.refreshButtons();
                }
            }
            default -> {
                if (target != null) target.setStatus(message);
            }
        }
    }

    /** Full translation key for a result; a bare name such as {@code saved} gets the result prefix. */
    private static String resultKey(String op, boolean ok, String messageKey) {
        if (messageKey == null || messageKey.isBlank()) {
            if (!ok) return RESULT_PREFIX + "io_error";
            return switch (op == null ? "" : op) {
                case "delete" -> RESULT_PREFIX + "deleted";
                case "convert" -> RESULT_PREFIX + "converted";
                default -> RESULT_PREFIX + "saved";
            };
        }
        String trimmed = messageKey.trim();
        return trimmed.indexOf('.') < 0 ? RESULT_PREFIX + trimmed : trimmed;
    }

    private static Component resultMessage(String key, String fileId, boolean ok) {
        ChatFormatting color = !ok
            ? ChatFormatting.RED
            : key.endsWith(".reload_required")
                ? ChatFormatting.YELLOW
                : ChatFormatting.GREEN;
        return Component.translatable(
            key,
            fileId == null ? "" : MappingFileNames.fileNameOf(fileId)
        ).withStyle(color);
    }

    /** "Error: the server did not respond". */
    static Component timeoutMessage() {
        return Component.translatable(
            "gui.attributification.mappings.status.error",
            Component.translatable("gui.attributification.mappings.status.timeout")
        ).withStyle(ChatFormatting.RED);
    }

    /** True while an editor (or one of its sub-screens) holds work that is not on the server yet. */
    private static boolean hasUnsavedWork(Screen screen) {
        if (screen instanceof MappingEditorScreen editor) {
            return editor.isDirty();
        }
        // An entry editor or the attribute picker sits on top of an editor
        // with an entry being changed right now.
        return (
            screen instanceof MappingEntryScreen ||
            screen instanceof AttributeSearchScreen
        );
    }

    /** The visible root screen, or the session's root while a sub-screen is open. */
    private static MappingsScreen target() {
        return current() instanceof MappingsScreen screen ? screen : root;
    }

    private static Screen current() {
        return ClientScreens.current();
    }

    /** A file the server cannot write: in a subfolder, or with characters a GUI file may not have. */
    static boolean isUnsupported(MappingFileEntry file) {
        return !MappingFileNames.isValidId(file.fileName());
    }

    // ── Instance state ────────────────────────────────────────────────────

    // The header holds the title and, under it, the status line.
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(
        this,
        45,
        60
    );

    private FileListWidget fileList;
    private EditBox newFileField;
    private Button createButton, editButton, deleteButton, convertButton;

    private List<MappingFileEntry> files = List.of();
    /** False until the first file list arrives, so "no files" is not shown while loading. */
    private boolean filesLoaded;
    private Component status;
    private int statusTimer;

    public MappingsScreen() {
        super(Component.translatable("gui.attributification.mappings.title"));
        root = this;
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        layout.addTitleHeader(title, font);

        fileList = layout.addToContents(new FileListWidget());

        // Footer row 1: new-file name field + Create.
        LinearLayout top = LinearLayout.horizontal()
            .spacing(8);
        newFileField = new EditBox(
            font,
            0,
            0,
            168,
            20,
            Component.translatable("gui.attributification.mappings.file_name")
        );
        newFileField.setMaxLength(MappingFileNames.MAX_NAME_LENGTH);
        newFileField.setHint(
            Component.translatable(
                "gui.attributification.mappings.file_name_hint"
            ).withStyle(ChatFormatting.DARK_GRAY)
        );
        // Latin letters, digits, '_' and '-' only: Minecraft rejects anything
        // else in a datapack path, which would break the whole pack.
        //? if >=26.1 {
        /*// EditBox lost setFilter: undo any edit that adds a character the name may not contain
        String[] lastValid = { "" };
        newFileField.setResponder(value -> {
            if (!MappingFileNames.isTypeable(value)) {
                newFileField.setValue(lastValid[0]);
                return;
            }
            lastValid[0] = value;
            refreshButtons();
        });
        *///?} else {
        newFileField.setFilter(MappingFileNames::isTypeable);
        newFileField.setResponder(value -> refreshButtons());
        //?}
        top.addChild(newFileField);

        createButton = top.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.new_file"),
                b -> createFile()
            )
                .width(80)
                .build()
        );

        // Footer row 2: actions on the selected file.
        LinearLayout bottom = LinearLayout.horizontal()
            .spacing(8);

        editButton = bottom.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.edit"),
                b -> openSelected()
            )
                .width(74)
                .build()
        );

        deleteButton = bottom.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.delete"),
                b -> confirmDelete()
            )
                .width(74)
                .build()
        );

        convertButton = bottom.addChild(
            Button.builder(
                Component.translatable(
                    "gui.attributification.mappings.convert_legacy",
                    legacyMappingsCount
                ),
                b -> convertLegacy()
            )
                .width(96)
                .build()
        );

        bottom.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.refresh"),
                b -> refreshFiles()
            )
                .width(64)
                .build()
        );

        bottom.addChild(
            Button.builder(CommonComponents.GUI_DONE, b -> onClose()).width(58).build()
        );

        LinearLayout footer = layout.addToFooter(
            LinearLayout.vertical().spacing(6)
        );
        footer.addChild(top);
        footer.addChild(bottom);

        layout.visitWidgets(this::addRenderableWidget);
        refreshPositions();
        if (filesLoaded) fileList.reload(files, null);
        refreshButtons();

        refreshFiles();
        requestAttributesIfMissing();
    }

    @Override
    protected void repositionElements() {
        refreshPositions();
    }

    private void refreshPositions() {
        layout.arrangeElements();
        fileList.updateSize(width, layout);
    }

    /** Keeps button enablement in sync with the current selection. */
    private void refreshButtons() {
        if (editButton == null) return;
        MappingFileEntry selected = selectedFile();
        boolean unsupported = selected != null && isUnsupported(selected);
        boolean loading = pendingOpenId != null;
        editButton.active = selected != null && !unsupported && !loading;
        deleteButton.active = selected != null && selected.editable() && !unsupported;
        createButton.active = !newFileField.getValue().isBlank();

        // A read-only file cannot be edited in place, but it can be overridden
        // by a copy in the world datapack — so the button offers that instead.
        boolean override = selected != null && !selected.editable();
        editButton.setMessage(
            Component.translatable(
                override
                    ? "gui.attributification.mappings.override"
                    : "gui.attributification.mappings.edit"
            )
        );
        Tooltip unsupportedTooltip = Tooltip.create(
            Component.translatable("gui.attributification.mappings.nested_tooltip")
        );
        editButton.setTooltip(
            unsupported
                ? unsupportedTooltip
                : override
                    ? Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.override_tooltip"
                        )
                    )
                    : null
        );

        boolean hasLegacy = legacyMappingsCount > 0;
        convertButton.visible = hasLegacy;
        convertButton.active = hasLegacy && convertTicks == 0;
        convertButton.setMessage(
            Component.translatable(
                "gui.attributification.mappings.convert_legacy",
                legacyMappingsCount
            )
        );

        if (unsupported) {
            deleteButton.setTooltip(unsupportedTooltip);
        } else if (override) {
            deleteButton.setTooltip(
                Tooltip.create(
                    Component.translatable(
                        "gui.attributification.mappings.read_only_tooltip"
                    )
                )
            );
        } else {
            deleteButton.setTooltip(null);
        }
    }

    private MappingFileEntry selectedFile() {
        FileEntry entry = fileList == null ? null : fileList.getSelected();
        return entry == null ? null : entry.file;
    }

    // ── Actions ───────────────────────────────────────────────────────────

    private void refreshFiles() {
        callbacks.requestFiles();
    }

    private void createFile() {
        String fileName = MappingFileNames.normalizeTypedName(
            newFileField.getValue()
        );
        if (fileName == null) {
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.status.invalid_name"
                ).withStyle(ChatFormatting.RED)
            );
            return;
        }
        String id = MappingFileNames.defaultId(fileName);
        for (MappingFileEntry file : files) {
            if (file.fileName().equalsIgnoreCase(id)) {
                setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.status.exists",
                        fileName
                    ).withStyle(ChatFormatting.RED)
                );
                return;
            }
        }
        newFileField.setValue("");
        List<EditableMapping> entries = new ArrayList<>();
        entries.add(new EditableMapping());
        ClientScreens.open(
            new MappingEditorScreen(this, id, new JsonObject(), entries, EditorMode.EDIT)
        );
    }

    private void openSelected() {
        MappingFileEntry file = selectedFile();
        if (file == null || pendingOpenId != null || isUnsupported(file)) return;
        pendingOpenId = file.fileName();
        pendingOpenTicks = RESPONSE_TIMEOUT_TICKS;
        setStatus(Component.translatable("gui.attributification.mappings.loading"));
        refreshButtons();
        callbacks.requestFileContent(file.fileName());
        requestAttributesIfMissing();
    }

    private void confirmDelete() {
        MappingFileEntry file = selectedFile();
        if (file == null || !file.editable() || isUnsupported(file)) return;
        ClientScreens.open(
            new ConfirmScreen(
                confirmed -> {
                    if (confirmed) {
                        // The result is shown when the server answers.
                        callbacks.deleteFile(file.fileName());
                        setStatus(
                            Component.translatable(
                                "gui.attributification.mappings.deleting"
                            )
                        );
                    }
                    ClientScreens.open(this);
                },
                Component.translatable(
                    "gui.attributification.mappings.confirm_delete"
                ),
                Component.literal(file.fileName())
            )
        );
    }

    private void convertLegacy() {
        if (legacyMappingsCount <= 0 || convertTicks > 0) return;
        convertTicks = RESPONSE_TIMEOUT_TICKS;
        refreshButtons();
        callbacks.convertLegacyMappings();
    }

    // ── Data in ───────────────────────────────────────────────────────────

    private void onFilesList(List<MappingFileEntry> newFiles) {
        this.files = List.copyOf(newFiles);
        this.filesLoaded = true;
        if (fileList == null) return;
        String previous = selectedFile() == null
            ? null
            : selectedFile().fileName();
        fileList.reload(files, previous);
        refreshButtons();
    }

    private void onFileContent(String fileName, String json) {
        MappingFileEntry file = null;
        for (MappingFileEntry candidate : files) {
            if (candidate.fileName().equals(fileName)) {
                file = candidate;
                break;
            }
        }
        // Unknown files are treated as read-only: saving one still works, it
        // just lands in the world datapack as an override.
        EditorMode mode = file != null && file.editable()
            ? EditorMode.EDIT
            : EditorMode.OVERRIDE;

        JsonObject template;
        List<EditableMapping> entries;
        try {
            template = EditableMapping.parseRoot(json);
            entries = EditableMapping.parseEntries(template);
        } catch (Exception e) {
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.status.parse_error",
                    String.valueOf(e.getMessage())
                ).withStyle(ChatFormatting.RED)
            );
            refreshButtons();
            return;
        }
        status = null;
        refreshButtons();
        ClientScreens.open(
            new MappingEditorScreen(this, fileName, template, entries, mode)
        );
    }

    void setStatus(Component text) {
        this.status = text;
        this.statusTimer = 160;
    }

    // ── Render ────────────────────────────────────────────────────────────

    @Override
    protected void renderOverlay(GuiGfx context, int mouseX, int mouseY, float delta) {

        if (!filesLoaded) {
            context.centeredText(
                font,
                Component.translatable("gui.attributification.mappings.loading"),
                width / 2,
                layout.getHeaderHeight() + 24,
                0xFFA0A0A0
            );
        } else if (files.isEmpty()) {
            context.centeredText(
                font,
                Component.translatable("gui.attributification.mappings.no_files"),
                width / 2,
                layout.getHeaderHeight() + 24,
                0xFFA0A0A0
            );
        }

        // Below the title, inside the header, so it never covers either.
        if (statusTimer > 0 && status != null) {
            context.centeredText(
                font,
                status,
                width / 2,
                layout.getHeaderHeight() - 12,
                0xFFFFFFFF
            );
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (statusTimer > 0) statusTimer--;
        if (pendingOpenId != null && --pendingOpenTicks <= 0) {
            pendingOpenId = null;
            setStatus(timeoutMessage());
            refreshButtons();
        }
        if (convertTicks > 0 && --convertTicks == 0) {
            setStatus(timeoutMessage());
            refreshButtons();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ── File list ─────────────────────────────────────────────────────────

    private class FileListWidget
        extends ObjectSelectionList<FileEntry> {

        FileListWidget() {
            super(
                Minecraft.getInstance(),
                MappingsScreen.this.width,
                MappingsScreen.this.layout.getContentHeight(),
                MappingsScreen.this.layout.getHeaderHeight(),
                24
            );
        }

        @Override
        public int getRowWidth() {
            return Math.min(320, MappingsScreen.this.width - 80);
        }

        void reload(List<MappingFileEntry> files, String reselect) {
            clearEntries();
            for (MappingFileEntry file : files) {
                FileEntry entry = new FileEntry(file);
                addEntry(entry);
                if (file.fileName().equals(reselect)) setSelected(entry);
            }
        }

        @Override
        public void setSelected(FileEntry entry) {
            super.setSelected(entry);
            MappingsScreen.this.refreshButtons();
        }
    }

    private class FileEntry extends CompatObjectEntry<FileEntry> {

        private final MappingFileEntry file;
        private final Component badge;
        private final int badgeColor;
        private long lastClickTime;

        FileEntry(MappingFileEntry file) {
            this.file = file;
            if (isUnsupported(file)) {
                badge = Component.translatable("gui.attributification.mappings.nested");
                badgeColor = 0xFFB07070;
            } else if (file.editable()) {
                badge = Component.translatable("gui.attributification.mappings.world");
                badgeColor = 0xFF70B070;
            } else {
                badge = Component.translatable("gui.attributification.mappings.read_only");
                badgeColor = 0xFF808080;
            }
        }

        @Override
        public Component getNarration() {
            return Component.translatable(
                "gui.attributification.mappings.file_narration",
                file.fileName(),
                badge
            );
        }

        @Override
        protected void renderEntry(
            GuiGfx context,
            int x,
            int y,
            int entryWidth,
            int entryHeight,
            int mouseX,
            int mouseY,
            boolean hovered,
            float tickDelta
        ) {
            var textRenderer = MappingsScreen.this.font;
            int textY = y + (entryHeight - 9) / 2;

            // Right-hand badge first, so the name can be clipped against it.
            int badgeWidth = textRenderer.width(badge);
            context.text(
                textRenderer,
                badge,
                x + entryWidth - badgeWidth - 4,
                textY,
                badgeColor
            );

            // "namespace/name.json" — the namespace is dimmed, since it only
            // matters when two datapacks ship a file of the same name.
            String id = file.fileName();
            String namespace = MappingFileNames.namespaceOf(id) + "/";
            String name = MappingFileNames.fileNameOf(id);

            int nameLimit = x + entryWidth - badgeWidth - 10;
            context.enableScissor(x + 4, y, Math.max(x + 4, nameLimit), y + entryHeight);
            int nsX = context.text(
                textRenderer,
                Component.literal(namespace).withStyle(ChatFormatting.DARK_GRAY),
                x + 4,
                textY,
                0xFF555555
            );
            context.text(
                textRenderer,
                Component.literal(name),
                nsX,
                textY,
                file.editable() && !isUnsupported(file) ? 0xFFFFFFFF : 0xFFA0A0A0
            );
            context.disableScissor();
        }

        @Override
        protected boolean onClick(Click click) {
            MappingsScreen.this.fileList.setSelected(this);
            long now = Util.getMillis();
            if (now - lastClickTime < 250L) {
                MappingsScreen.this.openSelected();
            }
            lastClickTime = now;
            return true;
        }
    }
}
//?} else {
/*import com.google.gson.JsonObject;
import dev.utherhel.attributification.gui.MappingFileNames;
import dev.utherhel.attributification.gui.network.MappingFileEntry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/^*
 * Root screen of the mappings GUI: browses the mapping datapack files that the
 * server reported and opens {@link MappingEditorScreen} for one of them.
 * <p>
 * Layout follows the vanilla three-part convention (header / scrolling body /
 * footer) so nothing is ever drawn on top of a widget, and all networking for
 * the whole GUI is funnelled through the static {@code deliver*} methods.
 * Results of save / delete / convert / read come back from the server through
 * {@link #deliverOpResult}; nothing is reported as done before that.
 ^/
public class MappingsScreen extends Screen {

    // ── Platform bridge ───────────────────────────────────────────────────

    public interface Callbacks {
        void requestFiles();
        void requestFileContent(String fileName);
        void saveFile(String fileName, String jsonContent);
        void deleteFile(String fileName);
        void requestAttributesList();
        void convertLegacyMappings();
    }

    /^* Replaced by each loader's client setup; no-op until then. ^/
    public static Callbacks callbacks = new Callbacks() {
        @Override
        public void requestFiles() {}

        @Override
        public void requestFileContent(String fileName) {}

        @Override
        public void saveFile(String fileName, String jsonContent) {}

        @Override
        public void deleteFile(String fileName) {}

        @Override
        public void requestAttributesList() {}

        @Override
        public void convertLegacyMappings() {}
    };

    // ── Shared client state ───────────────────────────────────────────────

    /^* How long the GUI waits for the server to answer a request: 10 seconds. ^/
    static final int RESPONSE_TIMEOUT_TICKS = 200;

    private static final String RESULT_PREFIX = "gui.attributification.mappings.result.";

    /^*
     * Attribute IDs from the server. Cached statically so the search popup
     * works no matter which sub-screen is open when the packet arrives.
     ^/
    private static List<String> attributeCache = List.of();
    private static Set<String> attributeSet = Set.of();
    /^* Bumped whenever the attribute list changes, so open screens notice a late one. ^/
    private static int attributesVersion;

    private static int legacyMappingsCount;

    /^* File whose content was requested and not answered yet; {@code null} when nothing is loading. ^/
    private static String pendingOpenId;
    private static int pendingOpenTicks;
    /^* Ticks left to wait for the answer to Convert; 0 when no conversion is pending. ^/
    private static int convertTicks;
    /^* The editor whose save is waiting for the server's answer. ^/
    private static MappingEditorScreen savingEditor;

    /^* Root screen of the current GUI session: gets results while a sub-screen is open. ^/
    private static MappingsScreen root;

    static List<String> attributes() {
        return attributeCache;
    }

    static Set<String> knownAttributes() {
        return attributeSet;
    }

    static int attributesVersion() {
        return attributesVersion;
    }

    static void requestAttributesIfMissing() {
        if (attributeCache.isEmpty()) callbacks.requestAttributesList();
    }

    /^* Called by the editor when it sends a save, so the answer can be routed back to it. ^/
    static void beginSave(MappingEditorScreen editor) {
        savingEditor = editor;
    }

    /^* Called by the editor when it stops waiting (timeout). ^/
    static void endSave(MappingEditorScreen editor) {
        if (savingEditor == editor) savingEditor = null;
    }

    /^*
     * Forgets everything cached for the current server: attribute list, legacy
     * count and requests still waiting for an answer. Called on disconnect.
     ^/
    public static void resetClientState() {
        attributeCache = List.of();
        attributeSet = Set.of();
        attributesVersion++;
        legacyMappingsCount = 0;
        pendingOpenId = null;
        pendingOpenTicks = 0;
        convertTicks = 0;
        savingEditor = null;
        root = null;
    }

    // ── Static delivery (called from the loader payload handlers) ─────────

    public static void deliverOpen() {
        Screen screen = current();
        if (screen instanceof MappingsScreen open) {
            open.refreshFiles();
            return;
        }
        // Reopening must not throw away an edit in progress.
        if (hasUnsavedWork(screen)) {
            if (root != null) root.refreshFiles();
            return;
        }
        Minecraft.getInstance().setScreen(new MappingsScreen());
    }

    public static void deliverFilesList(List<MappingFileEntry> files) {
        MappingsScreen target = target();
        if (target != null) target.onFilesList(files);
    }

    public static void deliverFileContent(String fileName, String json) {
        // Only the answer to the file that is loading: a late answer for an
        // earlier click must not open a different file.
        if (pendingOpenId == null || !pendingOpenId.equals(fileName)) return;
        pendingOpenId = null;
        if (current() instanceof MappingsScreen screen) {
            screen.onFileContent(fileName, json);
        } else if (root != null) {
            root.refreshButtons();
        }
    }

    public static void deliverAttributes(List<String> attributes) {
        attributeCache = List.copyOf(attributes);
        attributeSet = Set.copyOf(attributes);
        attributesVersion++;
    }

    public static void deliverLegacyCount(int count) {
        legacyMappingsCount = Math.max(0, count);
        convertTicks = 0;
        MappingsScreen target = target();
        if (target != null) {
            target.refreshButtons();
            if (count > 0) {
                target.setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.status.legacy_found",
                        count
                    )
                );
            }
        }
    }

    /^*
     * The server's answer to a request.
     *
     * @param op         {@code save}, {@code delete}, {@code convert} or {@code read}
     * @param fileId     the file the request was about ({@code null} for convert)
     * @param ok         whether it succeeded
     * @param messageKey translation key of the message, or its last part after
     *                   {@code gui.attributification.mappings.result.}; may be empty
     ^/
    public static void deliverOpResult(
        String op,
        String fileId,
        boolean ok,
        String messageKey
    ) {
        String key = resultKey(op, ok, messageKey);
        Component message = resultMessage(key, fileId, ok);
        MappingsScreen target = target();
        switch (op == null ? "" : op) {
            case "save" -> {
                MappingEditorScreen editor = savingEditor;
                if (editor != null && editor.isFor(fileId)) {
                    savingEditor = null;
                    editor.onSaveResult(ok, key, message);
                } else if (target != null) {
                    target.setStatus(message);
                }
                if (ok && target != null) target.refreshFiles();
            }
            case "delete" -> {
                if (target != null) {
                    target.setStatus(message);
                    target.refreshFiles();
                }
            }
            case "convert" -> {
                convertTicks = 0;
                int converted = legacyMappingsCount;
                if (ok) {
                    legacyMappingsCount = 0;
                    if (key.equals(RESULT_PREFIX + "converted")) {
                        message = Component.translatable(
                            "gui.attributification.mappings.status.legacy_converted",
                            converted
                        ).withStyle(ChatFormatting.GREEN);
                    }
                }
                if (target != null) {
                    target.setStatus(message);
                    target.refreshButtons();
                    if (ok) target.refreshFiles();
                }
            }
            case "read" -> {
                // Success arrives as the file content itself.
                if (ok) return;
                if (pendingOpenId != null && (fileId == null || pendingOpenId.equals(fileId))) {
                    pendingOpenId = null;
                }
                if (target != null) {
                    target.setStatus(message);
                    target.refreshButtons();
                }
            }
            default -> {
                if (target != null) target.setStatus(message);
            }
        }
    }

    /^* Full translation key for a result; a bare name such as {@code saved} gets the result prefix. ^/
    private static String resultKey(String op, boolean ok, String messageKey) {
        if (messageKey == null || messageKey.isBlank()) {
            if (!ok) return RESULT_PREFIX + "io_error";
            return switch (op == null ? "" : op) {
                case "delete" -> RESULT_PREFIX + "deleted";
                case "convert" -> RESULT_PREFIX + "converted";
                default -> RESULT_PREFIX + "saved";
            };
        }
        String trimmed = messageKey.trim();
        return trimmed.indexOf('.') < 0 ? RESULT_PREFIX + trimmed : trimmed;
    }

    private static Component resultMessage(String key, String fileId, boolean ok) {
        ChatFormatting color = !ok
            ? ChatFormatting.RED
            : key.endsWith(".reload_required")
                ? ChatFormatting.YELLOW
                : ChatFormatting.GREEN;
        return Component.translatable(
            key,
            fileId == null ? "" : MappingFileNames.fileNameOf(fileId)
        ).withStyle(color);
    }

    /^* "Error: the server did not respond". ^/
    static Component timeoutMessage() {
        return Component.translatable(
            "gui.attributification.mappings.status.error",
            Component.translatable("gui.attributification.mappings.status.timeout")
        ).withStyle(ChatFormatting.RED);
    }

    /^* True while an editor (or one of its sub-screens) holds work that is not on the server yet. ^/
    private static boolean hasUnsavedWork(Screen screen) {
        if (screen instanceof MappingEditorScreen editor) {
            return editor.isDirty();
        }
        // An entry editor or the attribute picker sits on top of an editor
        // with an entry being changed right now.
        return (
            screen instanceof MappingEntryScreen ||
            screen instanceof AttributeSearchScreen
        );
    }

    /^* The visible root screen, or the session's root while a sub-screen is open. ^/
    private static MappingsScreen target() {
        return current() instanceof MappingsScreen screen ? screen : root;
    }

    private static Screen current() {
        return Minecraft.getInstance().screen;
    }

    /^* A file the server cannot write: in a subfolder, or with characters a GUI file may not have. ^/
    static boolean isUnsupported(MappingFileEntry file) {
        return !MappingFileNames.isValidId(file.fileName());
    }

    // ── Instance state ────────────────────────────────────────────────────

    // The header holds the title and, under it, the status line.
    private static final int HEADER_HEIGHT = 45;
    private static final int FOOTER_HEIGHT = 60;
    /^* Total width of the footer's row 2 — the grid column both rows share. ^/
    private static final int ROW_WIDTH = 398;

    private FileListWidget fileList;
    private EditBox newFileField;
    private Button createButton, editButton, deleteButton, convertButton;
    private Button refreshButton, doneButton;

    private List<MappingFileEntry> files = List.of();
    /^* False until the first file list arrives, so "no files" is not shown while loading. ^/
    private boolean filesLoaded;
    private Component status;
    private int statusTimer;

    public MappingsScreen() {
        super(Component.translatable("gui.attributification.mappings.title"));
        root = this;
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        fileList = new FileListWidget();

        newFileField = new EditBox(
            font,
            0,
            0,
            168,
            20,
            Component.translatable("gui.attributification.mappings.file_name")
        );
        newFileField.setMaxLength(MappingFileNames.MAX_NAME_LENGTH);
        newFileField.setHint(
            Component.translatable(
                "gui.attributification.mappings.file_name_hint"
            ).withStyle(ChatFormatting.DARK_GRAY)
        );
        newFileField.setFilter(MappingFileNames::isTypeable);
        newFileField.setResponder(value -> refreshButtons());

        createButton = Button.builder(
            Component.translatable("gui.attributification.mappings.new_file"),
            b -> createFile()
        ).bounds(0, 0, 80, 20).build();

        editButton = Button.builder(
            Component.translatable("gui.attributification.mappings.edit"),
            b -> openSelected()
        ).bounds(0, 0, 74, 20).build();

        deleteButton = Button.builder(
            Component.translatable("gui.attributification.mappings.delete"),
            b -> confirmDelete()
        ).bounds(0, 0, 74, 20).build();

        convertButton = Button.builder(
            Component.translatable(
                "gui.attributification.mappings.convert_legacy",
                legacyMappingsCount
            ),
            b -> convertLegacy()
        ).bounds(0, 0, 96, 20).build();

        refreshButton = Button.builder(
            Component.translatable("gui.attributification.mappings.refresh"),
            b -> refreshFiles()
        ).bounds(0, 0, 64, 20).build();

        doneButton = Button.builder(
            CommonComponents.GUI_DONE, b -> onClose()
        ).bounds(0, 0, 58, 20).build();

        addRenderableWidget(fileList);
        addRenderableWidget(newFileField);
        addRenderableWidget(createButton);
        addRenderableWidget(editButton);
        addRenderableWidget(deleteButton);
        addRenderableWidget(convertButton);
        addRenderableWidget(refreshButton);
        addRenderableWidget(doneButton);

        refreshPositions();
        if (filesLoaded) fileList.reload(files, null);
        refreshButtons();

        refreshFiles();
        requestAttributesIfMissing();
    }

    @Override
    protected void repositionElements() {
        // 1.20.1 calls this on every return to an already-initialized screen
        // and on resize, without clearing children first — so re-init would
        // duplicate every widget. Only repositioning is needed.
        refreshPositions();
    }

    /^* Applies the footer/list layout for the current screen size. ^/
    private void refreshPositions() {
        int footerX = (width - ROW_WIDTH) / 2;
        int row1Y = height - FOOTER_HEIGHT + 7;
        int row2Y = height - FOOTER_HEIGHT + 33;
        //? if >=1.20.3 {
        fileList.setRectangle(width, height - HEADER_HEIGHT - FOOTER_HEIGHT, 0, HEADER_HEIGHT);
        //?} else {
        /^fileList.updateSize(width, height, HEADER_HEIGHT, height - FOOTER_HEIGHT);
        ^///?}
        newFileField.setPosition(footerX, row1Y);
        createButton.setPosition(footerX + 176, row1Y);
        editButton.setPosition(footerX, row2Y);
        deleteButton.setPosition(footerX + 82, row2Y);
        convertButton.setPosition(footerX + 164, row2Y);
        refreshButton.setPosition(footerX + 268, row2Y);
        doneButton.setPosition(footerX + 340, row2Y);
    }

    /^* Keeps button enablement in sync with the current selection. ^/
    private void refreshButtons() {
        if (editButton == null) return;
        MappingFileEntry selected = selectedFile();
        boolean unsupported = selected != null && isUnsupported(selected);
        boolean loading = pendingOpenId != null;
        editButton.active = selected != null && !unsupported && !loading;
        deleteButton.active = selected != null && selected.editable() && !unsupported;
        createButton.active = !newFileField.getValue().isBlank();

        // A read-only file cannot be edited in place, but it can be overridden
        // by a copy in the world datapack — so the button offers that instead.
        boolean override = selected != null && !selected.editable();
        editButton.setMessage(
            Component.translatable(
                override
                    ? "gui.attributification.mappings.override"
                    : "gui.attributification.mappings.edit"
            )
        );
        Tooltip unsupportedTooltip = Tooltip.create(
            Component.translatable("gui.attributification.mappings.nested_tooltip")
        );
        editButton.setTooltip(
            unsupported
                ? unsupportedTooltip
                : override
                    ? Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.override_tooltip"
                        )
                    )
                    : null
        );

        boolean hasLegacy = legacyMappingsCount > 0;
        convertButton.visible = hasLegacy;
        convertButton.active = hasLegacy && convertTicks == 0;
        convertButton.setMessage(
            Component.translatable(
                "gui.attributification.mappings.convert_legacy",
                legacyMappingsCount
            )
        );

        if (unsupported) {
            deleteButton.setTooltip(unsupportedTooltip);
        } else if (override) {
            deleteButton.setTooltip(
                Tooltip.create(
                    Component.translatable(
                        "gui.attributification.mappings.read_only_tooltip"
                    )
                )
            );
        } else {
            deleteButton.setTooltip(null);
        }
    }

    private MappingFileEntry selectedFile() {
        FileEntry entry = fileList == null ? null : fileList.getSelected();
        return entry == null ? null : entry.file;
    }

    // ── Actions ───────────────────────────────────────────────────────────

    private void refreshFiles() {
        callbacks.requestFiles();
    }

    private void createFile() {
        String fileName = MappingFileNames.normalizeTypedName(
            newFileField.getValue()
        );
        if (fileName == null) {
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.status.invalid_name"
                ).withStyle(ChatFormatting.RED)
            );
            return;
        }
        String id = MappingFileNames.defaultId(fileName);
        for (MappingFileEntry file : files) {
            if (file.fileName().equalsIgnoreCase(id)) {
                setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.status.exists",
                        fileName
                    ).withStyle(ChatFormatting.RED)
                );
                return;
            }
        }
        newFileField.setValue("");
        List<EditableMapping> entries = new ArrayList<>();
        entries.add(new EditableMapping());
        Minecraft.getInstance().setScreen(
            new MappingEditorScreen(this, id, new JsonObject(), entries, EditorMode.EDIT)
        );
    }

    private void openSelected() {
        MappingFileEntry file = selectedFile();
        if (file == null || pendingOpenId != null || isUnsupported(file)) return;
        pendingOpenId = file.fileName();
        pendingOpenTicks = RESPONSE_TIMEOUT_TICKS;
        setStatus(Component.translatable("gui.attributification.mappings.loading"));
        refreshButtons();
        callbacks.requestFileContent(file.fileName());
        requestAttributesIfMissing();
    }

    private void confirmDelete() {
        MappingFileEntry file = selectedFile();
        if (file == null || !file.editable() || isUnsupported(file)) return;
        Minecraft.getInstance().setScreen(
            new ConfirmScreen(
                confirmed -> {
                    if (confirmed) {
                        // The result is shown when the server answers.
                        callbacks.deleteFile(file.fileName());
                        setStatus(
                            Component.translatable(
                                "gui.attributification.mappings.deleting"
                            )
                        );
                    }
                    Minecraft.getInstance().setScreen(this);
                },
                Component.translatable(
                    "gui.attributification.mappings.confirm_delete"
                ),
                Component.literal(file.fileName())
            )
        );
    }

    private void convertLegacy() {
        if (legacyMappingsCount <= 0 || convertTicks > 0) return;
        convertTicks = RESPONSE_TIMEOUT_TICKS;
        refreshButtons();
        callbacks.convertLegacyMappings();
    }

    // ── Data in ───────────────────────────────────────────────────────────

    private void onFilesList(List<MappingFileEntry> newFiles) {
        this.files = List.copyOf(newFiles);
        this.filesLoaded = true;
        if (fileList == null) return;
        String previous = selectedFile() == null
            ? null
            : selectedFile().fileName();
        fileList.reload(files, previous);
        refreshButtons();
    }

    private void onFileContent(String fileName, String json) {
        MappingFileEntry file = null;
        for (MappingFileEntry candidate : files) {
            if (candidate.fileName().equals(fileName)) {
                file = candidate;
                break;
            }
        }
        // Unknown files are treated as read-only: saving one still works, it
        // just lands in the world datapack as an override.
        EditorMode mode = file != null && file.editable()
            ? EditorMode.EDIT
            : EditorMode.OVERRIDE;

        JsonObject template;
        List<EditableMapping> entries;
        try {
            template = EditableMapping.parseRoot(json);
            entries = EditableMapping.parseEntries(template);
        } catch (Exception e) {
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.status.parse_error",
                    String.valueOf(e.getMessage())
                ).withStyle(ChatFormatting.RED)
            );
            refreshButtons();
            return;
        }
        status = null;
        refreshButtons();
        Minecraft.getInstance().setScreen(
            new MappingEditorScreen(this, fileName, template, entries, mode)
        );
    }

    void setStatus(Component text) {
        this.status = text;
        this.statusTimer = 160;
    }

    // ── Render ────────────────────────────────────────────────────────────

    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        context.drawCenteredString(
            font,
            title,
            width / 2,
            12,
            0xFFFFFF
        );

        if (!filesLoaded) {
            context.drawCenteredString(
                font,
                Component.translatable("gui.attributification.mappings.loading"),
                width / 2,
                HEADER_HEIGHT + 24,
                0xFFA0A0A0
            );
        } else if (files.isEmpty()) {
            context.drawCenteredString(
                font,
                Component.translatable("gui.attributification.mappings.no_files"),
                width / 2,
                HEADER_HEIGHT + 24,
                0xFFA0A0A0
            );
        }

        // Below the title, inside the header, so it never covers either.
        if (statusTimer > 0 && status != null) {
            context.drawCenteredString(
                font,
                status,
                width / 2,
                HEADER_HEIGHT - 12,
                0xFFFFFFFF
            );
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (statusTimer > 0) statusTimer--;
        if (pendingOpenId != null && --pendingOpenTicks <= 0) {
            pendingOpenId = null;
            setStatus(timeoutMessage());
            refreshButtons();
        }
        if (convertTicks > 0 && --convertTicks == 0) {
            setStatus(timeoutMessage());
            refreshButtons();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ── File list ─────────────────────────────────────────────────────────

    private class FileListWidget
        extends ObjectSelectionList<FileEntry> {

        FileListWidget() {
            super(
                Minecraft.getInstance(),
                MappingsScreen.this.width,
                //? if >=1.20.3 {
                MappingsScreen.this.height - HEADER_HEIGHT - FOOTER_HEIGHT,
                HEADER_HEIGHT,
                //?} else {
                /^MappingsScreen.this.height,
                HEADER_HEIGHT,
                MappingsScreen.this.height - FOOTER_HEIGHT,
                ^///?}
                24
            );
        }

        @Override
        public int getRowWidth() {
            return Math.min(320, MappingsScreen.this.width - 80);
        }

        protected int getScrollbarPosition() {
            return width / 2 + getRowWidth() / 2 + 10;
        }

        void reload(List<MappingFileEntry> files, String reselect) {
            clearEntries();
            for (MappingFileEntry file : files) {
                FileEntry entry = new FileEntry(file);
                addEntry(entry);
                if (file.fileName().equals(reselect)) setSelected(entry);
            }
        }

        @Override
        public void setSelected(FileEntry entry) {
            super.setSelected(entry);
            MappingsScreen.this.refreshButtons();
        }
    }

    private class FileEntry extends ObjectSelectionList.Entry<FileEntry> {

        private final MappingFileEntry file;
        private final Component badge;
        private final int badgeColor;
        private long lastClickTime;

        FileEntry(MappingFileEntry file) {
            this.file = file;
            if (isUnsupported(file)) {
                badge = Component.translatable("gui.attributification.mappings.nested");
                badgeColor = 0xFFB07070;
            } else if (file.editable()) {
                badge = Component.translatable("gui.attributification.mappings.world");
                badgeColor = 0xFF70B070;
            } else {
                badge = Component.translatable("gui.attributification.mappings.read_only");
                badgeColor = 0xFF808080;
            }
        }

        @Override
        public Component getNarration() {
            return Component.translatable(
                "gui.attributification.mappings.file_narration",
                file.fileName(),
                badge
            );
        }

        @Override
        public void render(
            GuiGraphics context,
            int index,
            int y,
            int x,
            int entryWidth,
            int entryHeight,
            int mouseX,
            int mouseY,
            boolean hovered,
            float tickDelta
        ) {
            var textRenderer = MappingsScreen.this.font;
            int textY = y + (entryHeight - 9) / 2;

            // Right-hand badge first, so the name can be clipped against it.
            int badgeWidth = textRenderer.width(badge);
            context.drawString(
                textRenderer,
                badge,
                x + entryWidth - badgeWidth - 4,
                textY,
                badgeColor
            );

            // "namespace/name.json" — the namespace is dimmed, since it only
            // matters when two datapacks ship a file of the same name.
            String id = file.fileName();
            String namespace = MappingFileNames.namespaceOf(id) + "/";
            String name = MappingFileNames.fileNameOf(id);

            int nameLimit = x + entryWidth - badgeWidth - 10;
            context.enableScissor(x + 4, y, Math.max(x + 4, nameLimit), y + entryHeight);
            int nsX = context.drawString(
                textRenderer,
                Component.literal(namespace).withStyle(ChatFormatting.DARK_GRAY),
                x + 4,
                textY,
                0xFF555555
            );
            context.drawString(
                textRenderer,
                Component.literal(name),
                nsX,
                textY,
                file.editable() && !isUnsupported(file) ? 0xFFFFFFFF : 0xFFA0A0A0
            );
            context.disableScissor();
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            MappingsScreen.this.fileList.setSelected(this);
            long now = Util.getMillis();
            if (now - lastClickTime < 250L) {
                MappingsScreen.this.openSelected();
            }
            lastClickTime = now;
            return true;
        }
    }
}
*///?}
