package dev.utherhel.attributification.client.gui;

//? if >=1.20.5 {
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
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
import dev.utherhel.attributification.client.gui.compat.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Searchable picker for a registered attribute ID.
 * <p>
 * Always returns to {@code parent} — both on pick and on cancel — instead of
 * clearing the screen stack.  The list is read from
 * {@link MappingsScreen#attributes()} and refreshed when it arrives after the
 * screen opened.
 */
//? if fabric {
@Environment(EnvType.CLIENT)
//?}
class AttributeSearchScreen extends CompatScreen {

    // GLFW key codes; 26.3 no longer puts LWJGL GLFW on the compile classpath
    private static final int KEY_ENTER = 257;
    private static final int KEY_KP_ENTER = 335;

    private final Screen parent;
    private final Consumer<String> onSelect;
    private final List<String> allAttributes = new ArrayList<>();
    private int seenAttributesVersion;

    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(
        this,
        58,
        40
    );

    private EditBox searchField;
    private ResultList results;
    private Button selectButton;

    AttributeSearchScreen(
        Screen parent,
        Consumer<String> onSelect
    ) {
        super(
            Component.translatable(
                "gui.attributification.mappings.attribute_search.title"
            )
        );
        this.parent = parent;
        this.onSelect = onSelect;
        loadAttributes();
    }

    /** Takes the current attribute list from the shared cache. */
    private void loadAttributes() {
        allAttributes.clear();
        allAttributes.addAll(MappingsScreen.attributes());
        allAttributes.sort(Comparator.naturalOrder());
        seenAttributesVersion = MappingsScreen.attributesVersion();
    }

    @Override
    public void tick() {
        super.tick();
        // A list that arrives while the picker is open shows up right away.
        if (MappingsScreen.attributesVersion() != seenAttributesVersion) {
            loadAttributes();
            if (results != null && searchField != null) {
                results.filter(searchField.getValue());
            }
        }
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        layout.addTitleHeader(title, font);

        searchField = new EditBox(
            font,
            0,
            0,
            220,
            20,
            Component.translatable("gui.attributification.mappings.attribute_search")
        );
        searchField.setMaxLength(256);
        searchField.setHint(
            Component.translatable(
                "gui.attributification.mappings.attribute_search"
            ).withStyle(ChatFormatting.DARK_GRAY)
        );
        searchField.setResponder(query -> results.filter(query));

        results = layout.addToContents(new ResultList());

        LinearLayout footer = layout.addToFooter(
            LinearLayout.horizontal().spacing(8)
        );
        selectButton = footer.addChild(
            Button.builder(
                Component.translatable("gui.attributification.mappings.select"),
                b -> confirmSelection()
            )
                .width(100)
                .build()
        );
        footer.addChild(
            Button.builder(CommonComponents.GUI_CANCEL, b -> onClose())
                .width(100)
                .build()
        );

        layout.visitWidgets(this::addRenderableWidget);
        // The search field sits in the header area, positioned manually below
        // the title so it never overlaps the heading text.
        addRenderableWidget(searchField);

        refreshPositions();
        results.filter(searchField.getValue());
        setInitialFocus(searchField);

        if (allAttributes.isEmpty()) {
            MappingsScreen.requestAttributesIfMissing();
        }
    }

    @Override
    protected void repositionElements() {
        refreshPositions();
    }

    private void refreshPositions() {
        layout.arrangeElements();
        results.updateSize(width, layout);
        searchField.setPosition(width / 2 - 110, 30);
        refreshButtons();
    }

    private void refreshButtons() {
        if (selectButton != null) {
            selectButton.active = results != null &&
            results.getSelected() != null;
        }
    }

    // ── Selection ─────────────────────────────────────────────────────────

    private void confirmSelection() {
        ResultEntry entry = results.getSelected();
        if (entry == null) return;
        onSelect.accept(entry.id);
        onClose();
    }

    @Override
    public void onClose() {
        ClientScreens.open(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected boolean onKeyPressed(int keyCode, int scanCode, int modifiers) {
        // Enter confirms the highlighted result.
        if ((keyCode == KEY_ENTER || keyCode == KEY_KP_ENTER) && results.getSelected() != null) {
            confirmSelection();
            return true;
        }
        return false;
    }

    @Override
    protected void renderOverlay(GuiGfx ctx, int mouseX, int mouseY, float delta) {

        if (allAttributes.isEmpty()) {
            ctx.centeredText(
                font,
                Component.translatable(
                    "gui.attributification.mappings.status.no_attributes"
                ),
                width / 2,
                layout.getHeaderHeight() + 20,
                0xFFFF5555
            );
        } else if (results.getItemCount() == 0) {
            ctx.centeredText(
                font,
                Component.translatable(
                    "gui.attributification.mappings.no_matches"
                ),
                width / 2,
                layout.getHeaderHeight() + 20,
                0xFFA0A0A0
            );
        }
    }

    // ── Result list ───────────────────────────────────────────────────────

    private class ResultList
        extends ObjectSelectionList<ResultEntry> {

        ResultList() {
            super(
                Minecraft.getInstance(),
                AttributeSearchScreen.this.width,
                AttributeSearchScreen.this.layout.getContentHeight(),
                AttributeSearchScreen.this.layout.getHeaderHeight(),
                16
            );
        }

        @Override
        public int getRowWidth() {
            return Math.min(360, AttributeSearchScreen.this.width - 60);
        }

        /** Case-insensitive substring match; exact prefixes rank first. */
        void filter(String query) {
            clearEntries();
            setSelected(null);

            String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            List<String> prefix = new ArrayList<>();
            List<String> contains = new ArrayList<>();

            for (String id : allAttributes) {
                String lower = id.toLowerCase(Locale.ROOT);
                if (needle.isEmpty() || lower.startsWith(needle)) {
                    prefix.add(id);
                } else if (lower.contains(needle)) {
                    contains.add(id);
                }
            }

            for (String id : prefix) addEntry(new ResultEntry(id));
            for (String id : contains) addEntry(new ResultEntry(id));

            setScrollAmount(0.0);
            refreshButtons();
        }

        @Override
        public int getItemCount() {
            return super.getItemCount();
        }

        @Override
        public void setSelected(ResultEntry entry) {
            super.setSelected(entry);
            AttributeSearchScreen.this.refreshButtons();
        }
    }

    private class ResultEntry
        extends CompatObjectEntry<ResultEntry> {

        private final String id;
        private long lastClickTime;

        ResultEntry(String id) {
            this.id = id;
        }

        @Override
        public Component getNarration() {
            return Component.literal(id);
        }

        @Override
        protected void renderEntry(
            GuiGfx ctx,
            int x,
            int y,
            int entryWidth,
            int entryHeight,
            int mouseX,
            int mouseY,
            boolean hovered,
            float delta
        ) {
            ctx.text(
                font,
                Component.literal(id),
                x + 3,
                y + (entryHeight - 9) / 2,
                hovered ? 0xFFFFFFA0 : 0xFFFFFFFF
            );
        }

        @Override
        protected boolean onClick(Click click) {
            results.setSelected(this);
            long now = Util.getMillis();
            if (now - lastClickTime < 250L) {
                confirmSelection();
            }
            lastClickTime = now;
            return true;
        }
    }
}
//?} else {
/*import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/^*
 * Searchable picker for a registered attribute ID.
 * <p>
 * Always returns to {@code parent} — both on pick and on cancel — instead of
 * clearing the screen stack.  The list is read from
 * {@link MappingsScreen#attributes()} and refreshed when it arrives after the
 * screen opened.
 ^/
class AttributeSearchScreen extends Screen {

    private static final int HEADER_HEIGHT = 58;
    private static final int FOOTER_HEIGHT = 40;

    private final Screen parent;
    private final Consumer<String> onSelect;
    private final List<String> allAttributes = new ArrayList<>();
    private int seenAttributesVersion;

    private EditBox searchField;
    private ResultList results;
    private Button selectButton;
    private Button cancelButton;

    AttributeSearchScreen(
        Screen parent,
        Consumer<String> onSelect
    ) {
        super(
            Component.translatable(
                "gui.attributification.mappings.attribute_search.title"
            )
        );
        this.parent = parent;
        this.onSelect = onSelect;
        loadAttributes();
    }

    /^* Takes the current attribute list from the shared cache. ^/
    private void loadAttributes() {
        allAttributes.clear();
        allAttributes.addAll(MappingsScreen.attributes());
        allAttributes.sort(Comparator.naturalOrder());
        seenAttributesVersion = MappingsScreen.attributesVersion();
    }

    @Override
    public void tick() {
        super.tick();
        // A list that arrives while the picker is open shows up right away.
        if (MappingsScreen.attributesVersion() != seenAttributesVersion) {
            loadAttributes();
            if (results != null && searchField != null) {
                results.filter(searchField.getValue());
            }
        }
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        results = new ResultList();

        searchField = new EditBox(
            font,
            0,
            0,
            220,
            20,
            Component.translatable("gui.attributification.mappings.attribute_search")
        );
        searchField.setMaxLength(256);
        searchField.setHint(
            Component.translatable(
                "gui.attributification.mappings.attribute_search"
            ).withStyle(ChatFormatting.DARK_GRAY)
        );
        searchField.setResponder(query -> results.filter(query));

        selectButton = Button.builder(
            Component.translatable("gui.attributification.mappings.select"),
            b -> confirmSelection()
        ).bounds(0, 0, 100, 20).build();

        cancelButton = Button.builder(
            CommonComponents.GUI_CANCEL, b -> onClose()
        ).bounds(0, 0, 100, 20).build();

        addRenderableWidget(results);
        addRenderableWidget(searchField);
        addRenderableWidget(selectButton);
        addRenderableWidget(cancelButton);

        refreshPositions();
        results.filter(searchField.getValue());
        setInitialFocus(searchField);

        if (allAttributes.isEmpty()) {
            MappingsScreen.requestAttributesIfMissing();
        }
    }

    @Override
    protected void repositionElements() {
        // 1.20.1 calls this on every return to an already-initialized screen
        // and on resize, without clearing children first — so re-init would
        // duplicate every widget. Only repositioning is needed.
        refreshPositions();
    }

    /^* Applies the header/footer/list layout for the current screen size. ^/
    private void refreshPositions() {
        //? if >=1.20.3 {
        results.setRectangle(width, height - HEADER_HEIGHT - FOOTER_HEIGHT, 0, HEADER_HEIGHT);
        //?} else {
        /^results.updateSize(width, height, HEADER_HEIGHT, height - FOOTER_HEIGHT);
        ^///?}
        searchField.setPosition(width / 2 - 110, 30);
        selectButton.setPosition((width - 208) / 2, height - FOOTER_HEIGHT + 10);
        cancelButton.setPosition(
            (width - 208) / 2 + 108,
            height - FOOTER_HEIGHT + 10
        );
    }

    private void refreshButtons() {
        if (selectButton != null) {
            selectButton.active = results != null &&
                results.getSelected() != null;
        }
    }

    // ── Selection ─────────────────────────────────────────────────────────

    private void confirmSelection() {
        ResultEntry entry = results.getSelected();
        if (entry == null) return;
        onSelect.accept(entry.id);
        onClose();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Enter confirms the highlighted result.
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && results.getSelected() != null) {
            confirmSelection();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        // The title is drawn below the search field, which sits in the header
        // area on top of it (matching the reference draw order).
        ctx.drawCenteredString(
            font,
            title,
            width / 2,
            25,
            0xFFFFFF
        );

        super.render(ctx, mouseX, mouseY, delta);

        if (allAttributes.isEmpty()) {
            ctx.drawCenteredString(
                font,
                Component.translatable(
                    "gui.attributification.mappings.status.no_attributes"
                ),
                width / 2,
                HEADER_HEIGHT + 20,
                0xFFFF5555
            );
        } else if (results.getItemCount() == 0) {
            ctx.drawCenteredString(
                font,
                Component.translatable(
                    "gui.attributification.mappings.no_matches"
                ),
                width / 2,
                HEADER_HEIGHT + 20,
                0xFFA0A0A0
            );
        }
    }

    // ── Result list ───────────────────────────────────────────────────────

    private class ResultList
        extends ObjectSelectionList<ResultEntry> {

        ResultList() {
            super(
                Minecraft.getInstance(),
                AttributeSearchScreen.this.width,
                //? if >=1.20.3 {
                AttributeSearchScreen.this.height - HEADER_HEIGHT - FOOTER_HEIGHT,
                HEADER_HEIGHT,
                //?} else {
                /^AttributeSearchScreen.this.height,
                HEADER_HEIGHT,
                AttributeSearchScreen.this.height - FOOTER_HEIGHT,
                ^///?}
                16
            );
        }

        @Override
        public int getRowWidth() {
            return Math.min(360, AttributeSearchScreen.this.width - 60);
        }

        protected int getScrollbarPosition() {
            return width / 2 + getRowWidth() / 2 + 10;
        }

        /^* Case-insensitive substring match; exact prefixes rank first. ^/
        void filter(String query) {
            clearEntries();
            setSelected(null);

            String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
            List<String> prefix = new ArrayList<>();
            List<String> contains = new ArrayList<>();

            for (String id : allAttributes) {
                String lower = id.toLowerCase(Locale.ROOT);
                if (needle.isEmpty() || lower.startsWith(needle)) {
                    prefix.add(id);
                } else if (lower.contains(needle)) {
                    contains.add(id);
                }
            }

            for (String id : prefix) addEntry(new ResultEntry(id));
            for (String id : contains) addEntry(new ResultEntry(id));

            setScrollAmount(0.0);
            refreshButtons();
        }

        @Override
        public int getItemCount() {
            return super.getItemCount();
        }

        @Override
        public void setSelected(ResultEntry entry) {
            super.setSelected(entry);
            AttributeSearchScreen.this.refreshButtons();
        }
    }

    private class ResultEntry
        extends ObjectSelectionList.Entry<ResultEntry> {

        private final String id;
        private long lastClickTime;

        ResultEntry(String id) {
            this.id = id;
        }

        @Override
        public Component getNarration() {
            return Component.literal(id);
        }

        @Override
        public void render(
            GuiGraphics ctx,
            int index,
            int y,
            int x,
            int entryWidth,
            int entryHeight,
            int mouseX,
            int mouseY,
            boolean hovered,
            float delta
        ) {
            ctx.drawString(
                font,
                Component.literal(id),
                x + 3,
                y + (entryHeight - 9) / 2,
                hovered ? 0xFFFFFFA0 : 0xFFFFFFFF
            );
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            results.setSelected(this);
            long now = Util.getMillis();
            if (now - lastClickTime < 250L) {
                confirmSelection();
            }
            lastClickTime = now;
            return true;
        }
    }
}
*///?}
