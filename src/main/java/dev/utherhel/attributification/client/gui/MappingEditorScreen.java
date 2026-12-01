package dev.utherhel.attributification.client.gui;

//? if >=1.20.5 {
import com.google.gson.JsonObject;
import dev.utherhel.attributification.gui.MappingFileNames;
import java.util.ArrayList;
import java.util.List;
//? if fabric {
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
//?}
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import dev.utherhel.attributification.client.gui.compat.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Displays the list of {@link EditableMapping} entries for one file and lets
 * the user add, remove, and edit them.  Clicking an entry opens
 * {@link MappingEntryScreen} for detailed editing.
 * <p>
 * Leaving with unsaved changes, removing a filled entry and saving incomplete
 * entries all ask first; a save counts as done only when the server says so.
 */
//? if fabric {
@Environment(EnvType.CLIENT)
//?}
class MappingEditorScreen extends CompatScreen {

    private final MappingsScreen parent;
    private final String fileId;
    /** The file's root object: keys besides {@code mappings} are written back unchanged. */
    private final JsonObject template;
    private final List<EditableMapping> entries;
    private final EditorMode mode;
    /** The file as it was opened or last saved; any other state is unsaved work. */
    private String savedSnapshot;
    /** What the save in flight sent, which becomes {@link #savedSnapshot} once the server accepts it. */
    private String sentSnapshot;

    // The header holds the title and, under it, the status line.
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(
        this,
        45,
        50
    );

    private EntryListWidget entryList;
    private Button saveButton;
    private Component status;
    private int statusTimer;
    private boolean saving;
    private int saveTicks;

    MappingEditorScreen(
        MappingsScreen parent,
        String fileId,
        JsonObject template,
        List<EditableMapping> entries,
        EditorMode mode
    ) {
        super(
            Component.translatable(
                mode.isOverride()
                    ? "gui.attributification.mappings.override.title"
                    : "gui.attributification.mappings.editor.title",
                MappingFileNames.fileNameOf(fileId)
            )
        );
        this.parent = parent;
        this.fileId = fileId;
        this.template = template == null ? new JsonObject() : template.deepCopy();
        this.entries = new ArrayList<>(entries);
        this.mode = mode;
        this.savedSnapshot = snapshot();
    }

    @Override
    protected void init() {
        layout.addTitleHeader(title, font);

        entryList = layout.addToContents(new EntryListWidget());

        LinearLayout footer = layout.addToFooter(
            LinearLayout.horizontal().spacing(8)
        );

        footer.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.add_mapping"),
                b -> {
                    entries.add(new EditableMapping());
                    entryList.reload();
                    entryList.scrollToBottom();
                }
            )
                .width(100)
                .build()
        );

        // Saving is available in both modes; for a read-only source it writes
        // an overriding copy into the world datapack rather than editing it.
        saveButton = footer.addChild(
            Button.builder(
                Component.translatable(
                    mode.isOverride()
                        ? "gui.attributification.mappings.save_override"
                        : "gui.attributification.mappings.save"
                ),
                b -> save()
            )
                .width(mode.isOverride() ? 110 : 60)
                .build()
        );
        if (mode.isOverride()) {
            saveButton.setTooltip(
                Tooltip.create(
                    Component.translatable(
                        "gui.attributification.mappings.override_tooltip"
                    )
                )
            );
        }
        saveButton.active = !saving;

        footer.addChild(
            Button.builder(CommonComponents.GUI_BACK, b -> onClose()).width(60).build()
        );

        layout.visitWidgets(this::addRenderableWidget);
        refreshPositions();
    }

    @Override
    protected void repositionElements() {
        refreshPositions();
    }

    private void refreshPositions() {
        layout.arrangeElements();
        entryList.updateSize(width, layout);
    }

    // ── State ─────────────────────────────────────────────────────────────

    private String snapshot() {
        return EditableMapping.snapshot(template, entries);
    }

    /** True when the entries differ from what was opened or last saved. */
    boolean isDirty() {
        return !snapshot().equals(savedSnapshot);
    }

    boolean isFor(String id) {
        return fileId.equals(id);
    }

    private void setStatus(Component text) {
        this.status = text;
        this.statusTimer = 160;
    }

    // ── Save ──────────────────────────────────────────────────────────────

    private void save() {
        if (saving) return;
        // The same checks as the loader: an entry it would skip is fixed here,
        // not discovered after a /reload.
        for (int i = 0; i < entries.size(); i++) {
            EditableMapping m = entries.get(i);
            Component problem = m.isComplete() ? m.numberProblem() : null;
            if (problem != null) {
                setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.invalid.entry",
                        i + 1,
                        problem
                    ).withStyle(ChatFormatting.RED)
                );
                return;
            }
        }
        int incomplete = EditableMapping.countIncomplete(entries);
        if (incomplete > 0) {
            ClientScreens.open(
                new ConfirmScreen(
                    confirmed -> {
                        ClientScreens.open(this);
                        if (confirmed) send();
                    },
                    Component.translatable(
                        "gui.attributification.mappings.confirm_incomplete"
                    ),
                    Component.translatable(
                        "gui.attributification.mappings.confirm_incomplete.desc",
                        incomplete
                    )
                )
            );
            return;
        }
        send();
    }

    private void send() {
        String json = EditableMapping.serializeFile(template, entries);
        if (!dev.utherhel.attributification.gui.network.JsonText.fitsToServer(json)) {
            // too big for one packet to the server: keep the editor open instead of losing the connection
            int count = EditableMapping.countComplete(entries);
            if (minecraft != null && minecraft.player != null) {
                //? if >=26.1 {
                /*minecraft.player.sendSystemMessage(Component.translatable(
                    "gui.attributification.mappings.too_large", count));
                *///?} else {
                minecraft.player.displayClientMessage(Component.translatable(
                    "gui.attributification.mappings.too_large", count), false);
                //?}
            }
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.result.too_large",
                    MappingFileNames.fileNameOf(fileId)
                ).withStyle(ChatFormatting.RED)
            );
            return;
        }
        saving = true;
        saveTicks = MappingsScreen.RESPONSE_TIMEOUT_TICKS;
        sentSnapshot = snapshot();
        if (saveButton != null) saveButton.active = false;
        setStatus(Component.translatable("gui.attributification.mappings.saving"));
        MappingsScreen.beginSave(this);
        MappingsScreen.callbacks.saveFile(fileId, json);
    }

    /** The server's answer to this editor's save; called by {@link MappingsScreen#deliverOpResult}. */
    void onSaveResult(boolean ok, String key, Component message) {
        saving = false;
        if (saveButton != null) saveButton.active = true;
        if (!ok) {
            setStatus(message);
            return;
        }
        if (sentSnapshot != null) savedSnapshot = sentSnapshot;
        sentSnapshot = null;
        // A plain "saved" keeps the message that says where the file went.
        parent.setStatus(
            key.endsWith(".result.saved")
                ? Component.translatable(
                    mode.isOverride()
                        ? "gui.attributification.mappings.status.overridden"
                        : "gui.attributification.mappings.status.saved",
                    MappingFileNames.fileNameOf(fileId)
                ).withStyle(ChatFormatting.GREEN)
                : message
        );
        if (ClientScreens.current() == this && !isDirty()) {
            ClientScreens.open(parent);
        } else {
            setStatus(message);
        }
    }

    // ── Leaving ───────────────────────────────────────────────────────────

    @Override
    public void onClose() {
        // Back and Esc both land here.
        if (!isDirty()) {
            ClientScreens.open(parent);
            return;
        }
        ClientScreens.open(
            new ConfirmScreen(
                discard -> ClientScreens.open(discard ? parent : this),
                Component.translatable("gui.attributification.mappings.confirm_discard"),
                Component.translatable(
                    "gui.attributification.mappings.confirm_discard.desc"
                )
            )
        );
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (statusTimer > 0 && !saving) statusTimer--;
        if (saving && --saveTicks <= 0) {
            saving = false;
            sentSnapshot = null;
            MappingsScreen.endSave(this);
            if (saveButton != null) saveButton.active = true;
            setStatus(MappingsScreen.timeoutMessage());
        }
    }

    @Override
    protected void renderOverlay(GuiGfx context, int mouseX, int mouseY, float delta) {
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

    // ── Entry list ────────────────────────────────────────────────────────

    private class EntryListWidget extends ContainerObjectSelectionList<MappingRow> {

        EntryListWidget() {
            super(
                Minecraft.getInstance(),
                MappingEditorScreen.this.width,
                MappingEditorScreen.this.layout.getContentHeight(),
                MappingEditorScreen.this.layout.getHeaderHeight(),
                28
            );
            reload();
        }

        @Override
        public int getRowWidth() {
            return Math.min(480, MappingEditorScreen.this.width - 60);
        }

        void reload() {
            clearEntries();
            for (int i = 0; i < entries.size(); i++) {
                addEntry(new MappingRow(i));
            }
        }

        void scrollToBottom() {
            //? if >=1.21.4 {
            /*setScrollAmount(maxScrollAmount());
            *///?} else {
            setScrollAmount(getMaxScroll());
            //?}
        }
    }

    private class MappingRow extends CompatContainerEntry<MappingRow> {

        private final int index;
        private final Button editBtn;
        private final Button removeBtn;
        /** Built once per row: the list is rebuilt whenever an entry changes. */
        private final Component number;
        private final Component summary;

        MappingRow(int index) {
            this.index = index;
            EditableMapping mapping = entries.get(index);
            // Red number: the entry will not be saved as it is.
            boolean broken = !mapping.isBlank() && (
                !mapping.isComplete() || mapping.numberProblem() != null
            );
            this.number = Component.translatable(
                "gui.attributification.mappings.entry_number",
                index + 1
            ).withStyle(broken ? ChatFormatting.RED : ChatFormatting.DARK_GRAY);
            this.summary = mapping.summary();
            this.editBtn = Button.builder(
                Component.translatable("gui.attributification.mappings.edit"),
                b -> openEntry(index)
            )
                .width(50)
                .build();
            this.removeBtn = Button.builder(
                Component.translatable(
                    "gui.attributification.mappings.remove_mapping"
                ),
                b -> removeEntry(index)
            )
                .width(50)
                .build();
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
            int mid = y + (entryHeight - 9) / 2;

            // Entry number badge
            context.text(
                MappingEditorScreen.this.font,
                number,
                x + 2,
                mid,
                0xFFFFFFFF
            );

            // Summary — clipped to avoid overlapping buttons
            int summaryX = x + 22;
            int summaryMaxX = x + entryWidth - 108;
            if (summaryMaxX > summaryX) {
                context.enableScissor(summaryX, y, summaryMaxX, y + entryHeight);
                context.text(
                    MappingEditorScreen.this.font,
                    summary,
                    summaryX,
                    mid,
                    0xFFFFFFFF
                );
                context.disableScissor();
            }

            // Buttons on the right
            int btnRight = x + entryWidth - 4;
            removeBtn.setPosition(btnRight - 50, y + (entryHeight - 20) / 2);
            context.render(removeBtn, mouseX, mouseY, tickDelta);
            editBtn.setPosition(
                btnRight - 104,
                y + (entryHeight - 20) / 2
            );
            context.render(editBtn, mouseX, mouseY, tickDelta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(editBtn, removeBtn);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(editBtn, removeBtn);
        }
    }

    /** Edits a copy of the entry; it replaces the original only on Done. */
    private void openEntry(int index) {
        ClientScreens.open(
            new MappingEntryScreen(
                this,
                entries.get(index),
                edited -> {
                    if (index < entries.size()) {
                        entries.set(index, edited);
                        entryList.reload();
                    }
                }
            )
        );
    }

    private void removeEntry(int index) {
        EditableMapping mapping = entries.get(index);
        if (mapping.isBlank()) {
            doRemove(index);
            return;
        }
        ClientScreens.open(
            new ConfirmScreen(
                confirmed -> {
                    if (confirmed) doRemove(index);
                    ClientScreens.open(this);
                },
                Component.translatable("gui.attributification.mappings.confirm_remove"),
                mapping.summary()
            )
        );
    }

    private void doRemove(int index) {
        if (index < entries.size()) {
            entries.remove(index);
            entryList.reload();
        }
    }
}
//?} else {
/*import com.google.gson.JsonObject;
import dev.utherhel.attributification.gui.MappingFileNames;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/^*
 * Displays the list of {@link EditableMapping} entries for one file and lets
 * the user add, remove, and edit them.  Clicking an entry opens
 * {@link MappingEntryScreen} for detailed editing.
 * <p>
 * Leaving with unsaved changes, removing a filled entry and saving incomplete
 * entries all ask first; a save counts as done only when the server says so.
 ^/
class MappingEditorScreen extends Screen {

    // The header holds the title and, under it, the status line.
    private static final int HEADER_HEIGHT = 45;
    private static final int FOOTER_HEIGHT = 50;
    /^* Total footer row width: 100 + 8 + save (60/110) + 8 + 60. ^/
    private static final int FOOTER_WIDTH_EDIT = 236;
    private static final int FOOTER_WIDTH_OVERRIDE = 286;

    private final MappingsScreen parent;
    private final String fileId;
    /^* The file's root object: keys besides {@code mappings} are written back unchanged. ^/
    private final JsonObject template;
    private final List<EditableMapping> entries;
    private final EditorMode mode;
    /^* The file as it was opened or last saved; any other state is unsaved work. ^/
    private String savedSnapshot;
    /^* What the save in flight sent, which becomes {@link #savedSnapshot} once the server accepts it. ^/
    private String sentSnapshot;

    private EntryListWidget entryList;
    private Button addButton, saveButton, backButton;
    private Component status;
    private int statusTimer;
    private boolean saving;
    private int saveTicks;

    MappingEditorScreen(
        MappingsScreen parent,
        String fileId,
        JsonObject template,
        List<EditableMapping> entries,
        EditorMode mode
    ) {
        super(
            Component.translatable(
                mode.isOverride()
                    ? "gui.attributification.mappings.override.title"
                    : "gui.attributification.mappings.editor.title",
                MappingFileNames.fileNameOf(fileId)
            )
        );
        this.parent = parent;
        this.fileId = fileId;
        this.template = template == null ? new JsonObject() : template.deepCopy();
        this.entries = new ArrayList<>(entries);
        this.mode = mode;
        this.savedSnapshot = snapshot();
    }

    @Override
    protected void init() {
        entryList = new EntryListWidget();

        addButton = Button.builder(
            Component.translatable("gui.attributification.mappings.add_mapping"),
            b -> {
                entries.add(new EditableMapping());
                entryList.reload();
                entryList.scrollToBottom();
            }
        ).bounds(0, 0, 100, 20).build();

        saveButton = Button.builder(
            Component.translatable(
                mode.isOverride()
                    ? "gui.attributification.mappings.save_override"
                    : "gui.attributification.mappings.save"
            ),
            b -> save()
        ).bounds(0, 0, mode.isOverride() ? 110 : 60, 20).build();

        if (mode.isOverride()) {
            saveButton.setTooltip(
                Tooltip.create(
                    Component.translatable(
                        "gui.attributification.mappings.override_tooltip"
                    )
                )
            );
        }
        saveButton.active = !saving;

        backButton = Button.builder(
            CommonComponents.GUI_BACK, b -> onClose()
        ).bounds(0, 0, 60, 20).build();

        addRenderableWidget(entryList);
        addRenderableWidget(addButton);
        addRenderableWidget(saveButton);
        addRenderableWidget(backButton);

        refreshPositions();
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
        //? if >=1.20.3 {
        entryList.setRectangle(width, height - HEADER_HEIGHT - FOOTER_HEIGHT, 0, HEADER_HEIGHT);
        //?} else {
        /^entryList.updateSize(width, height, HEADER_HEIGHT, height - FOOTER_HEIGHT);
        ^///?}
        int footerWidth = mode.isOverride()
            ? FOOTER_WIDTH_OVERRIDE
            : FOOTER_WIDTH_EDIT;
        int saveWidth = mode.isOverride() ? 110 : 60;
        int footerX = (width - footerWidth) / 2;
        int footerY = height - FOOTER_HEIGHT + 15;
        addButton.setPosition(footerX, footerY);
        saveButton.setPosition(footerX + 108, footerY);
        backButton.setPosition(footerX + 108 + saveWidth + 8, footerY);
    }

    // ── State ─────────────────────────────────────────────────────────────

    private String snapshot() {
        return EditableMapping.snapshot(template, entries);
    }

    /^* True when the entries differ from what was opened or last saved. ^/
    boolean isDirty() {
        return !snapshot().equals(savedSnapshot);
    }

    boolean isFor(String id) {
        return fileId.equals(id);
    }

    private void setStatus(Component text) {
        this.status = text;
        this.statusTimer = 160;
    }

    // ── Save ──────────────────────────────────────────────────────────────

    private void save() {
        if (saving) return;
        // The same checks as the loader: an entry it would skip is fixed here,
        // not discovered after a /reload.
        for (int i = 0; i < entries.size(); i++) {
            EditableMapping m = entries.get(i);
            Component problem = m.isComplete() ? m.numberProblem() : null;
            if (problem != null) {
                setStatus(
                    Component.translatable(
                        "gui.attributification.mappings.invalid.entry",
                        i + 1,
                        problem
                    ).withStyle(ChatFormatting.RED)
                );
                return;
            }
        }
        int incomplete = EditableMapping.countIncomplete(entries);
        if (incomplete > 0) {
            minecraft.setScreen(
                new ConfirmScreen(
                    confirmed -> {
                        minecraft.setScreen(this);
                        if (confirmed) send();
                    },
                    Component.translatable(
                        "gui.attributification.mappings.confirm_incomplete"
                    ),
                    Component.translatable(
                        "gui.attributification.mappings.confirm_incomplete.desc",
                        incomplete
                    )
                )
            );
            return;
        }
        send();
    }

    private void send() {
        String json = EditableMapping.serializeFile(template, entries);
        if (!dev.utherhel.attributification.gui.network.JsonText.fitsToServer(json)) {
            // too big for one packet to the server: keep the editor open instead of losing the connection
            int count = EditableMapping.countComplete(entries);
            if (minecraft != null && minecraft.player != null) {
                minecraft.player.displayClientMessage(Component.translatable(
                    "gui.attributification.mappings.too_large", count), false);
            }
            setStatus(
                Component.translatable(
                    "gui.attributification.mappings.result.too_large",
                    MappingFileNames.fileNameOf(fileId)
                ).withStyle(ChatFormatting.RED)
            );
            return;
        }
        saving = true;
        saveTicks = MappingsScreen.RESPONSE_TIMEOUT_TICKS;
        sentSnapshot = snapshot();
        if (saveButton != null) saveButton.active = false;
        setStatus(Component.translatable("gui.attributification.mappings.saving"));
        MappingsScreen.beginSave(this);
        MappingsScreen.callbacks.saveFile(fileId, json);
    }

    /^* The server's answer to this editor's save; called by {@link MappingsScreen#deliverOpResult}. ^/
    void onSaveResult(boolean ok, String key, Component message) {
        saving = false;
        if (saveButton != null) saveButton.active = true;
        if (!ok) {
            setStatus(message);
            return;
        }
        if (sentSnapshot != null) savedSnapshot = sentSnapshot;
        sentSnapshot = null;
        // A plain "saved" keeps the message that says where the file went.
        parent.setStatus(
            key.endsWith(".result.saved")
                ? Component.translatable(
                    mode.isOverride()
                        ? "gui.attributification.mappings.status.overridden"
                        : "gui.attributification.mappings.status.saved",
                    MappingFileNames.fileNameOf(fileId)
                ).withStyle(ChatFormatting.GREEN)
                : message
        );
        if (minecraft.screen == this && !isDirty()) {
            minecraft.setScreen(parent);
        } else {
            setStatus(message);
        }
    }

    // ── Leaving ───────────────────────────────────────────────────────────

    @Override
    public void onClose() {
        // Back and Esc both land here.
        if (!isDirty()) {
            minecraft.setScreen(parent);
            return;
        }
        minecraft.setScreen(
            new ConfirmScreen(
                discard -> minecraft.setScreen(discard ? parent : this),
                Component.translatable("gui.attributification.mappings.confirm_discard"),
                Component.translatable(
                    "gui.attributification.mappings.confirm_discard.desc"
                )
            )
        );
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (statusTimer > 0 && !saving) statusTimer--;
        if (saving && --saveTicks <= 0) {
            saving = false;
            sentSnapshot = null;
            MappingsScreen.endSave(this);
            if (saveButton != null) saveButton.active = true;
            setStatus(MappingsScreen.timeoutMessage());
        }
    }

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

    // ── Entry list ────────────────────────────────────────────────────────

    private class EntryListWidget extends ContainerObjectSelectionList<MappingRow> {

        EntryListWidget() {
            super(
                Minecraft.getInstance(),
                MappingEditorScreen.this.width,
                //? if >=1.20.3 {
                MappingEditorScreen.this.height - HEADER_HEIGHT - FOOTER_HEIGHT,
                HEADER_HEIGHT,
                //?} else {
                /^MappingEditorScreen.this.height,
                HEADER_HEIGHT,
                MappingEditorScreen.this.height - FOOTER_HEIGHT,
                ^///?}
                28
            );
            reload();
        }

        @Override
        public int getRowWidth() {
            return Math.min(480, MappingEditorScreen.this.width - 60);
        }

        protected int getScrollbarPosition() {
            return width / 2 + getRowWidth() / 2 + 10;
        }

        void reload() {
            clearEntries();
            for (int i = 0; i < entries.size(); i++) {
                addEntry(new MappingRow(i));
            }
        }

        void scrollToBottom() {
            setScrollAmount(getMaxScroll());
        }
    }

    private class MappingRow extends ContainerObjectSelectionList.Entry<MappingRow> {

        private final int index;
        private final Button editBtn;
        private final Button removeBtn;
        /^* Built once per row: the list is rebuilt whenever an entry changes. ^/
        private final Component number;
        private final Component summary;

        MappingRow(int index) {
            this.index = index;
            EditableMapping mapping = entries.get(index);
            // Red number: the entry will not be saved as it is.
            boolean broken = !mapping.isBlank() && (
                !mapping.isComplete() || mapping.numberProblem() != null
            );
            this.number = Component.translatable(
                "gui.attributification.mappings.entry_number",
                index + 1
            ).withStyle(broken ? ChatFormatting.RED : ChatFormatting.DARK_GRAY);
            this.summary = mapping.summary();
            this.editBtn = Button.builder(
                Component.translatable("gui.attributification.mappings.edit"),
                b -> openEntry(index)
            )
                .width(50)
                .build();
            this.removeBtn = Button.builder(
                Component.translatable(
                    "gui.attributification.mappings.remove_mapping"
                ),
                b -> removeEntry(index)
            )
                .width(50)
                .build();
        }

        @Override
        public void render(
            GuiGraphics context,
            int idx,
            int y,
            int x,
            int entryWidth,
            int entryHeight,
            int mouseX,
            int mouseY,
            boolean hovered,
            float tickDelta
        ) {
            int mid = y + (entryHeight - 9) / 2;

            // Entry number badge
            context.drawString(
                MappingEditorScreen.this.font,
                number,
                x + 2,
                mid,
                0xFFFFFFFF
            );

            // Summary — clipped to avoid overlapping buttons
            int summaryX = x + 22;
            int summaryMaxX = x + entryWidth - 108;
            if (summaryMaxX > summaryX) {
                context.enableScissor(summaryX, y, summaryMaxX, y + entryHeight);
                context.drawString(
                    MappingEditorScreen.this.font,
                    summary,
                    summaryX,
                    mid,
                    0xFFFFFFFF
                );
                context.disableScissor();
            }

            // Buttons on the right
            int btnRight = x + entryWidth - 4;
            removeBtn.setPosition(btnRight - 50, y + (entryHeight - 20) / 2);
            removeBtn.render(context, mouseX, mouseY, tickDelta);
            editBtn.setPosition(
                btnRight - 104,
                y + (entryHeight - 20) / 2
            );
            editBtn.render(context, mouseX, mouseY, tickDelta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(editBtn, removeBtn);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(editBtn, removeBtn);
        }
    }

    private void openEntry(int index) {
        minecraft.setScreen(
            new MappingEntryScreen(
                this,
                entries.get(index),
                edited -> {
                    if (index < entries.size()) {
                        entries.set(index, edited);
                        entryList.reload();
                    }
                }
            )
        );
    }

    private void removeEntry(int index) {
        EditableMapping mapping = entries.get(index);
        if (mapping.isBlank()) {
            doRemove(index);
            return;
        }
        minecraft.setScreen(
            new ConfirmScreen(
                confirmed -> {
                    if (confirmed) doRemove(index);
                    minecraft.setScreen(this);
                },
                Component.translatable("gui.attributification.mappings.confirm_remove"),
                mapping.summary()
            )
        );
    }

    private void doRemove(int index) {
        if (index < entries.size()) {
            entries.remove(index);
            entryList.reload();
        }
    }
}
*///?}
