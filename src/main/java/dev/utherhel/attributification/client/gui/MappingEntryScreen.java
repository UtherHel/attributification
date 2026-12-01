package dev.utherhel.attributification.client.gui;

//? if >=1.20.5 {
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
//? if fabric {
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
//?}
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import dev.utherhel.attributification.client.gui.compat.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Detailed editor for a single {@link EditableMapping}.
 * <p>
 * Every control lives inside an {@link ContainerObjectSelectionList} row, which gives us
 * vanilla scrolling, clipping and — crucially — correct focus routing, so text
 * fields stay focused while typing.  The screen edits a copy of the entry:
 * Done hands the copy back (only when every number is valid), Cancel and Esc
 * drop it.  The row list is only rebuilt on explicit add/remove presses.
 */
//? if fabric {
@Environment(EnvType.CLIENT)
//?}
class MappingEntryScreen extends CompatScreen {

    private static final int ROW_H = 24;
    private static final int WIDGET_H = 20;
    /** Gap between the label column and the widget column. */
    private static final int LABEL_GAP = 8;
    private static final int SEARCH_W = 22;
    private static final int REMOVE_W = 22;

    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int INVALID_COLOR = 0xFFFF5555;
    private static final int UNKNOWN_COLOR = 0xFFFFFF55;

    private static final String EQUIVALENCE = "gui.attributification.mappings.equivalence";
    private static final String CONVERSION_EQUIVALENCE =
        "gui.attributification.mappings.conversion_equivalence";
    private static final String SUBTRACT_VALUE = "gui.attributification.mappings.subtract_value";

    private final Screen parent;
    private final EditableMapping original;
    /** The copy being edited; it reaches the file only through {@link #onDone}. */
    private final EditableMapping mapping;
    private final Consumer<EditableMapping> onDone;
    /** Text of each number field, kept across row rebuilds so a half-typed value survives. */
    private final Map<String, String> numberText = new HashMap<>();
    private final List<NumberRow> numberRows = new ArrayList<>();
    private final List<IdRow> idRows = new ArrayList<>();

    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(
        this,
        33,
        50
    );

    private OptionListWidget list;
    private Button doneButton;
    private int labelColumnWidth;
    /** Why Done is disabled, shown above the buttons; {@code null} when everything is valid. */
    private Component problem;
    private int seenAttributesVersion;

    MappingEntryScreen(
        Screen parent,
        EditableMapping original,
        Consumer<EditableMapping> onDone
    ) {
        super(Component.translatable("gui.attributification.mappings.entry_edit"));
        this.parent = parent;
        this.original = original;
        this.mapping = original.copy();
        this.onDone = onDone;
        numberText.put(EQUIVALENCE, EditableMapping.format(mapping.equivalence));
        numberText.put(
            CONVERSION_EQUIVALENCE,
            EditableMapping.format(mapping.conversionEquivalence)
        );
        numberText.put(SUBTRACT_VALUE, EditableMapping.format(mapping.subtractValue));
        seenAttributesVersion = MappingsScreen.attributesVersion();
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        labelColumnWidth = computeLabelColumnWidth();
        layout.addTitleHeader(title, font);

        list = layout.addToContents(new OptionListWidget());

        LinearLayout footer = layout.addToFooter(
            LinearLayout.horizontal().spacing(8)
        );
        doneButton = footer.addChild(
            Button.builder(CommonComponents.GUI_DONE, b -> done()).width(80).build()
        );
        footer.addChild(
            Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).width(80).build()
        );

        layout.visitWidgets(this::addRenderableWidget);
        refreshPositions();
        revalidate();
    }

    @Override
    protected void repositionElements() {
        refreshPositions();
    }

    private void refreshPositions() {
        layout.arrangeElements();
        list.updateSize(width, layout);
    }

    // ── Done / Cancel ─────────────────────────────────────────────────────

    private void done() {
        revalidate();
        if (problem != null) return;
        onDone.accept(mapping);
        ClientScreens.open(parent);
    }

    /** Cancel and Esc: the copy is dropped, after asking if it was changed. */
    @Override
    public void onClose() {
        if (!changed()) {
            ClientScreens.open(parent);
            return;
        }
        ClientScreens.open(
            new ConfirmScreen(
                discard -> ClientScreens.open(discard ? parent : this),
                Component.translatable("gui.attributification.mappings.confirm_discard"),
                Component.translatable(
                    "gui.attributification.mappings.confirm_discard.entry"
                )
            )
        );
    }

    private boolean changed() {
        for (String text : numberText.values()) {
            if (EditableMapping.parseNumber(text) == null) return true;
        }
        return !EditableMapping.snapshot(null, List.of(mapping)).equals(
            EditableMapping.snapshot(null, List.of(original))
        );
    }

    /**
     * Checks the number fields like the server does: each must hold a finite
     * number and equivalence may not be 0; every attribute ID must be one the
     * loader can read. Done stays disabled until they do.
     */
    private void revalidate() {
        Component found = null;
        for (NumberRow row : numberRows) {
            boolean valid = EditableMapping.parseNumber(numberText.get(row.key)) != null;
            Component error = valid
                ? null
                : Component.translatable("gui.attributification.mappings.invalid.number");
            row.setError(error);
            if (found == null) found = error;
        }
        if (found == null) {
            found = EditableMapping.numberProblem(
                mapping.equivalence,
                mapping.conversionEquivalence,
                mapping.subtractValue
            );
            if (found != null) {
                for (NumberRow row : numberRows) {
                    if (!row.key.equals(SUBTRACT_VALUE)) row.setError(found);
                }
            }
        }
        if (found == null) {
            found = mapping.idProblem();
        }
        problem = found == null ? null : found.copy().withStyle(ChatFormatting.RED);
        if (doneButton != null) {
            doneButton.active = found == null;
            doneButton.setTooltip(found == null ? null : Tooltip.create(found));
        }
    }

    @Override
    public void tick() {
        super.tick();
        // The attribute list may arrive after the screen opened.
        int version = MappingsScreen.attributesVersion();
        if (version != seenAttributesVersion) {
            seenAttributesVersion = version;
            for (IdRow row : idRows) row.refreshState();
        }
    }

    @Override
    protected void renderOverlay(GuiGfx ctx, int mouseX, int mouseY, float delta) {
        if (problem != null) {
            ctx.centeredText(
                font,
                problem,
                width / 2,
                height - layout.getFooterHeight() + 3,
                0xFFFFFFFF
            );
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Widest label text, so the widget column never overlaps a label. */
    private int computeLabelColumnWidth() {
        int max = 0;
        for (String key : new String[] {
            EQUIVALENCE,
            CONVERSION_EQUIVALENCE,
            SUBTRACT_VALUE,
            "gui.attributification.mappings.mode",
            "gui.attributification.mappings.operation_conversion",
        }) {
            max = Math.max(max, font.width(Component.translatable(key)));
        }
        return max;
    }

    // ── The list ──────────────────────────────────────────────────────────

    private class OptionListWidget extends ContainerObjectSelectionList<Row> {

        OptionListWidget() {
            super(
                Minecraft.getInstance(),
                MappingEntryScreen.this.width,
                MappingEntryScreen.this.layout.getContentHeight(),
                MappingEntryScreen.this.layout.getHeaderHeight(),
                ROW_H
            );
            rebuild();
        }

        @Override
        public int getRowWidth() {
            return Math.min(400, MappingEntryScreen.this.width - 80);
        }

        /**
         * Recreates all rows from the model.  Called on add/remove only —
         * never while typing — so focus is never yanked out of a field.
         */
        void rebuild() {
            //? if >=1.21.4 {
            /*double scroll = scrollAmount();
            *///?} else {
            double scroll = getScrollAmount();
            //?}
            clearEntries();
            idRows.clear();
            numberRows.clear();

            // ── Sources ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.source")
                )
            );
            for (int i = 0; i < mapping.sources.size(); i++) {
                addEntry(new IdRow(mapping.sources, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_source", () -> {
                    mapping.sources.add("");
                    rebuild();
                })
            );

            // ── Targets ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.target")
                )
            );
            for (int i = 0; i < mapping.targets.size(); i++) {
                addEntry(new IdRow(mapping.targets, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_target", () -> {
                    mapping.targets.add("");
                    rebuild();
                })
            );

            // ── Exclude ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.exclude")
                )
            );
            for (int i = 0; i < mapping.exclude.size(); i++) {
                addEntry(new IdRow(mapping.exclude, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_exclude", () -> {
                    mapping.exclude.add("");
                    rebuild();
                })
            );

            // ── Numbers & modes ───────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.tuning")
                )
            );
            addEntry(new NumberRow(EQUIVALENCE, v -> mapping.equivalence = v));
            addEntry(
                new NumberRow(
                    CONVERSION_EQUIVALENCE,
                    v -> mapping.conversionEquivalence = v
                )
            );
            addEntry(new NumberRow(SUBTRACT_VALUE, v -> mapping.subtractValue = v));
            addEntry(
                new WidgetRow(
                    "gui.attributification.mappings.mode",
                    width ->
                        //? if >=1.21.11 {
                        /*CycleButton.<EditableMapping.Mode>builder(EditableMapping.Mode::label, mapping.mode)
                        *///?} else {
                        CycleButton.<EditableMapping.Mode>builder(EditableMapping.Mode::label)
                            .withInitialValue(mapping.mode)
                        //?}
                            .withValues(EditableMapping.Mode.values())
                            .displayOnlyValue()
                            .withTooltip(mode -> Tooltip.create(mode.description()))
                            .create(
                                0,
                                0,
                                width,
                                WIDGET_H,
                                Component.translatable(
                                    "gui.attributification.mappings.mode"
                                ),
                                (btn, value) -> {
                                    mapping.mode = value;
                                    mapping.unknownMode = null;
                                }
                            )
                )
            );
            addEntry(
                new WidgetRow(
                    "gui.attributification.mappings.operation_conversion",
                    width ->
                        //? if >=1.21.11 {
                        /*CycleButton.<EditableMapping.OpConversion>builder(EditableMapping.OpConversion::label, mapping.operationConversion)
                        *///?} else {
                        CycleButton.<EditableMapping.OpConversion>builder(EditableMapping.OpConversion::label)
                            .withInitialValue(mapping.operationConversion)
                        //?}
                            .withValues(EditableMapping.OpConversion.values())
                            .displayOnlyValue()
                            .withTooltip(op -> Tooltip.create(
                                Component.translatable(
                                    "gui.attributification.mappings.operationConversion.desc"
                                )
                            ))
                            .create(
                                0,
                                0,
                                width,
                                WIDGET_H,
                                Component.translatable(
                                    "gui.attributification.mappings.operation_conversion"
                                ),
                                (btn, value) -> {
                                    mapping.operationConversion = value;
                                    mapping.unknownOperation = null;
                                }
                            )
                )
            );

            setScrollAmount(scroll);
            revalidate();
        }
    }

    // ── Rows ──────────────────────────────────────────────────────────────

    private abstract static class Row extends CompatContainerEntry<Row> {}

    /** A non-interactive section heading. */
    private class SectionRow extends Row {

        private final Component label;

        SectionRow(Component label) {
            this.label = label.copy().withStyle(ChatFormatting.YELLOW);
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
            // Sits at the bottom of its row so it reads as a header for what follows.
            ctx.text(
                font,
                label,
                x,
                y + entryHeight - 11,
                0xFFFFFFFF
            );
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of();
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(
                new NarratableEntry() {
                    @Override
                    public NarratableEntry.NarrationPriority narrationPriority() {
                        return NarratableEntry.NarrationPriority.HOVERED;
                    }

                    @Override
                    public void updateNarration(
                        NarrationElementOutput builder
                    ) {
                        builder.add(NarratedElementType.TITLE, label);
                    }
                }
            );
        }
    }

    /**
     * One attribute ID: a text field, a search button, and a remove button.
     * The field writes into {@code list[index]} directly — no rebuild — so
     * typing never loses focus.  A malformed ID turns red, an ID no attribute
     * has turns yellow.
     */
    private class IdRow extends Row {

        private final List<String> backing;
        private final int index;
        private final EditBox field;
        private final Button searchBtn;
        private final Button removeBtn;

        IdRow(List<String> backing, int index) {
            this.backing = backing;
            this.index = index;

            field = new EditBox(
                font,
                0,
                0,
                100,
                WIDGET_H,
                Component.translatable("gui.attributification.mappings.attribute_id")
            );
            field.setMaxLength(256);
            field.setValue(backing.get(index));
            field.setHint(
                Component.translatable(
                    "gui.attributification.mappings.attribute_id"
                ).withStyle(ChatFormatting.DARK_GRAY)
            );
            field.setResponder(value -> {
                if (index < backing.size()) backing.set(index, value.trim());
                refreshState();
                revalidate();
            });

            searchBtn = Button.builder(
                Component.translatable("gui.attributification.mappings.search_btn"),
                b ->
                    ClientScreens.open(
                        new AttributeSearchScreen(
                            MappingEntryScreen.this,
                            selected -> {
                                if (index < backing.size()) {
                                    backing.set(index, selected);
                                }
                                field.setValue(selected);
                                refreshState();
                            }
                        )
                    )
            )
                .width(SEARCH_W)
                .tooltip(
                    Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.search_tooltip"
                        )
                    )
                )
                .createNarration(
                    message -> Component.translatable(
                        "gui.attributification.mappings.search_tooltip"
                    )
                )
                .build();

            removeBtn = Button.builder(
                Component.translatable(
                    "gui.attributification.mappings.remove_btn"
                ).withStyle(ChatFormatting.RED),
                b -> {
                    if (index < backing.size()) {
                        backing.remove(index);
                        MappingEntryScreen.this.list.rebuild();
                    }
                }
            )
                .width(REMOVE_W)
                .tooltip(
                    Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.remove_id"
                        )
                    )
                )
                .createNarration(
                    message -> Component.translatable(
                        "gui.attributification.mappings.remove_id"
                    )
                )
                .build();

            idRows.add(this);
            refreshState();
        }

        /** Colours the field by what the server would make of the ID. */
        void refreshState() {
            EditableMapping.IdState state = EditableMapping.idState(
                field.getValue(),
                MappingsScreen.knownAttributes()
            );
            switch (state) {
                case INVALID -> {
                    field.setTextColor(INVALID_COLOR);
                    field.setTooltip(Tooltip.create(
                        Component.translatable("gui.attributification.mappings.id_invalid")
                    ));
                }
                case UNKNOWN -> {
                    field.setTextColor(UNKNOWN_COLOR);
                    field.setTooltip(Tooltip.create(
                        Component.translatable("gui.attributification.mappings.id_unknown")
                    ));
                }
                default -> {
                    field.setTextColor(TEXT_COLOR);
                    field.setTooltip(null);
                }
            }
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
            int top = y + (entryHeight - WIDGET_H) / 2;
            int right = x + entryWidth;

            removeBtn.setPosition(right - REMOVE_W, top);
            searchBtn.setPosition(right - REMOVE_W - 4 - SEARCH_W, top);

            int fieldW = Math.max(
                40,
                entryWidth - REMOVE_W - SEARCH_W - 8
            );
            field.setPosition(x, top);
            field.setWidth(fieldW);

            ctx.render(field, mouseX, mouseY, delta);
            ctx.render(searchBtn, mouseX, mouseY, delta);
            ctx.render(removeBtn, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(field, searchBtn, removeBtn);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(field, searchBtn, removeBtn);
        }
    }

    /** A single full-width "add another" button. */
    private class AddRow extends Row {

        private final Button button;

        AddRow(String labelKey, Runnable action) {
            button = Button.builder(
                Component.translatable(labelKey),
                b -> action.run()
            ).build();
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
            button.setPosition(x, y + (entryHeight - WIDGET_H) / 2);
            button.setWidth(entryWidth);
            ctx.render(button, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(button);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(button);
        }
    }

    /**
     * Label on the left, widget on the right.  The widget starts after the
     * widest label in the screen, so text and controls never overlap.
     */
    private class WidgetRow extends Row {

        private final Component label;
        private final net.minecraft.client.gui.components.AbstractWidget widget;

        WidgetRow(
            String labelKey,
            java.util.function.IntFunction<
                net.minecraft.client.gui.components.AbstractWidget
            > factory
        ) {
            this.label = Component.translatable(labelKey);
            this.widget = factory.apply(120);
        }

        /** Width available to the control once the label column is reserved. */
        private int widgetWidth(int entryWidth) {
            return Math.max(60, entryWidth - labelColumnWidth - LABEL_GAP);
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
            int w = widgetWidth(entryWidth);
            int top = y + (entryHeight - WIDGET_H) / 2;

            ctx.text(
                font,
                label,
                x,
                y + (entryHeight - 9) / 2,
                0xFFCCCCCC
            );

            widget.setPosition(x + entryWidth - w, top);
            widget.setWidth(w);
            ctx.render(widget, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(widget);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(widget);
        }
    }

    /**
     * A label and a numeric text field.  Empty, malformed and non-finite text
     * is invalid (never read as 0): the field turns red and Done is blocked.
     */
    private class NumberRow extends Row {

        private final String key;
        private final Component label;
        private final EditBox field;

        NumberRow(String labelKey, Consumer<Double> setter) {
            this.key = labelKey;
            this.label = Component.translatable(labelKey);
            field = new EditBox(
                font,
                0,
                0,
                80,
                WIDGET_H,
                Component.translatable(labelKey)
            );
            field.setMaxLength(32);
            field.setValue(numberText.getOrDefault(labelKey, ""));
            field.setResponder(value -> {
                numberText.put(key, value);
                Double parsed = EditableMapping.parseNumber(value);
                if (parsed != null) setter.accept(parsed);
                revalidate();
            });
            numberRows.add(this);
        }

        void setError(Component error) {
            field.setTextColor(error == null ? TEXT_COLOR : INVALID_COLOR);
            field.setTooltip(error == null ? null : Tooltip.create(error));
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
            int w = Math.max(60, entryWidth - labelColumnWidth - LABEL_GAP);
            int top = y + (entryHeight - WIDGET_H) / 2;

            ctx.text(
                font,
                label,
                x,
                y + (entryHeight - 9) / 2,
                0xFFCCCCCC
            );

            field.setPosition(x + entryWidth - w, top);
            field.setWidth(w);
            ctx.render(field, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(field);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(field);
        }
    }
}
//?} else {
/*import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/^*
 * Detailed editor for a single {@link EditableMapping}.
 * <p>
 * Every control lives inside an {@link ContainerObjectSelectionList} row, which gives us
 * vanilla scrolling, clipping and — crucially — correct focus routing, so text
 * fields stay focused while typing.  The screen edits a copy of the entry:
 * Done hands the copy back (only when every number is valid), Cancel and Esc
 * drop it.  The row list is only rebuilt on explicit add/remove presses.
 ^/
class MappingEntryScreen extends Screen {

    private static final int ROW_H = 24;
    private static final int WIDGET_H = 20;
    /^* Gap between the label column and the widget column. ^/
    private static final int LABEL_GAP = 8;
    private static final int SEARCH_W = 22;
    private static final int REMOVE_W = 22;
    private static final int HEADER_HEIGHT = 33;
    private static final int FOOTER_HEIGHT = 50;

    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int INVALID_COLOR = 0xFF5555;
    private static final int UNKNOWN_COLOR = 0xFFFF55;

    private static final String EQUIVALENCE = "gui.attributification.mappings.equivalence";
    private static final String CONVERSION_EQUIVALENCE =
        "gui.attributification.mappings.conversion_equivalence";
    private static final String SUBTRACT_VALUE = "gui.attributification.mappings.subtract_value";

    private final Screen parent;
    private final EditableMapping original;
    /^* The copy being edited; it reaches the file only through {@link #onDone}. ^/
    private final EditableMapping mapping;
    private final Consumer<EditableMapping> onDone;
    /^* Text of each number field, kept across row rebuilds so a half-typed value survives. ^/
    private final Map<String, String> numberText = new HashMap<>();
    private final List<NumberRow> numberRows = new ArrayList<>();
    private final List<IdRow> idRows = new ArrayList<>();

    private OptionListWidget list;
    private Button doneButton;
    private Button cancelButton;
    private int labelColumnWidth;
    /^* Why Done is disabled, shown above the buttons; {@code null} when everything is valid. ^/
    private Component problem;
    private int seenAttributesVersion;

    MappingEntryScreen(
        Screen parent,
        EditableMapping original,
        Consumer<EditableMapping> onDone
    ) {
        super(Component.translatable("gui.attributification.mappings.entry_edit"));
        this.parent = parent;
        this.original = original;
        this.mapping = original.copy();
        this.onDone = onDone;
        numberText.put(EQUIVALENCE, EditableMapping.format(mapping.equivalence));
        numberText.put(
            CONVERSION_EQUIVALENCE,
            EditableMapping.format(mapping.conversionEquivalence)
        );
        numberText.put(SUBTRACT_VALUE, EditableMapping.format(mapping.subtractValue));
        seenAttributesVersion = MappingsScreen.attributesVersion();
    }

    // ── Init ──────────────────────────────────────────────────────────────

    @Override
    protected void init() {
        labelColumnWidth = computeLabelColumnWidth();
        list = new OptionListWidget();

        doneButton = Button.builder(
            CommonComponents.GUI_DONE, b -> done()
        ).bounds(0, 0, 80, 20).build();
        cancelButton = Button.builder(
            CommonComponents.GUI_CANCEL, b -> onClose()
        ).bounds(0, 0, 80, 20).build();

        addRenderableWidget(list);
        addRenderableWidget(doneButton);
        addRenderableWidget(cancelButton);

        refreshPositions();
        revalidate();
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
        list.setRectangle(width, height - HEADER_HEIGHT - FOOTER_HEIGHT, 0, HEADER_HEIGHT);
        //?} else {
        /^list.updateSize(width, height, HEADER_HEIGHT, height - FOOTER_HEIGHT);
        ^///?}
        int footerY = height - FOOTER_HEIGHT + 15;
        doneButton.setPosition(width / 2 - 84, footerY);
        cancelButton.setPosition(width / 2 + 4, footerY);
    }

    // ── Done / Cancel ─────────────────────────────────────────────────────

    private void done() {
        revalidate();
        if (problem != null) return;
        onDone.accept(mapping);
        minecraft.setScreen(parent);
    }

    /^* Cancel and Esc: the copy is dropped, after asking if it was changed. ^/
    @Override
    public void onClose() {
        if (!changed()) {
            minecraft.setScreen(parent);
            return;
        }
        minecraft.setScreen(
            new ConfirmScreen(
                discard -> minecraft.setScreen(discard ? parent : this),
                Component.translatable("gui.attributification.mappings.confirm_discard"),
                Component.translatable(
                    "gui.attributification.mappings.confirm_discard.entry"
                )
            )
        );
    }

    private boolean changed() {
        for (String text : numberText.values()) {
            if (EditableMapping.parseNumber(text) == null) return true;
        }
        return !EditableMapping.snapshot(null, List.of(mapping)).equals(
            EditableMapping.snapshot(null, List.of(original))
        );
    }

    /^*
     * Checks the number fields like the server does: each must hold a finite
     * number and equivalence may not be 0; every attribute ID must be one the
     * loader can read. Done stays disabled until they do.
     ^/
    private void revalidate() {
        Component found = null;
        for (NumberRow row : numberRows) {
            boolean valid = EditableMapping.parseNumber(numberText.get(row.key)) != null;
            Component error = valid
                ? null
                : Component.translatable("gui.attributification.mappings.invalid.number");
            row.setError(error);
            if (found == null) found = error;
        }
        if (found == null) {
            found = EditableMapping.numberProblem(
                mapping.equivalence,
                mapping.conversionEquivalence,
                mapping.subtractValue
            );
            if (found != null) {
                for (NumberRow row : numberRows) {
                    if (!row.key.equals(SUBTRACT_VALUE)) row.setError(found);
                }
            }
        }
        if (found == null) {
            found = mapping.idProblem();
        }
        problem = found == null ? null : found.copy().withStyle(ChatFormatting.RED);
        if (doneButton != null) {
            doneButton.active = found == null;
            doneButton.setTooltip(found == null ? null : Tooltip.create(found));
        }
    }

    @Override
    public void tick() {
        super.tick();
        // The attribute list may arrive after the screen opened.
        int version = MappingsScreen.attributesVersion();
        if (version != seenAttributesVersion) {
            seenAttributesVersion = version;
            for (IdRow row : idRows) row.refreshState();
        }
    }

    @Override
    public void render(GuiGraphics ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);

        ctx.drawCenteredString(
            font,
            title,
            width / 2,
            12,
            0xFFFFFF
        );

        if (problem != null) {
            ctx.drawCenteredString(
                font,
                problem,
                width / 2,
                height - FOOTER_HEIGHT + 3,
                0xFFFFFFFF
            );
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /^* Widest label text, so the widget column never overlaps a label. ^/
    private int computeLabelColumnWidth() {
        int max = 0;
        for (String key : new String[] {
            EQUIVALENCE,
            CONVERSION_EQUIVALENCE,
            SUBTRACT_VALUE,
            "gui.attributification.mappings.mode",
            "gui.attributification.mappings.operation_conversion",
        }) {
            max = Math.max(max, font.width(Component.translatable(key)));
        }
        return max;
    }

    // ── The list ──────────────────────────────────────────────────────────

    private class OptionListWidget extends ContainerObjectSelectionList<Row> {

        OptionListWidget() {
            super(
                Minecraft.getInstance(),
                MappingEntryScreen.this.width,
                //? if >=1.20.3 {
                MappingEntryScreen.this.height - HEADER_HEIGHT - FOOTER_HEIGHT,
                HEADER_HEIGHT,
                //?} else {
                /^MappingEntryScreen.this.height,
                HEADER_HEIGHT,
                MappingEntryScreen.this.height - FOOTER_HEIGHT,
                ^///?}
                ROW_H
            );
            rebuild();
        }

        @Override
        public int getRowWidth() {
            return Math.min(400, MappingEntryScreen.this.width - 80);
        }

        protected int getScrollbarPosition() {
            return width / 2 + getRowWidth() / 2 + 10;
        }

        /^*
         * Recreates all rows from the model.  Called on add/remove only —
         * never while typing — so focus is never yanked out of a field.
         ^/
        void rebuild() {
            double scroll = getScrollAmount();
            clearEntries();
            idRows.clear();
            numberRows.clear();

            // ── Sources ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.source")
                )
            );
            for (int i = 0; i < mapping.sources.size(); i++) {
                addEntry(new IdRow(mapping.sources, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_source", () -> {
                    mapping.sources.add("");
                    rebuild();
                })
            );

            // ── Targets ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.target")
                )
            );
            for (int i = 0; i < mapping.targets.size(); i++) {
                addEntry(new IdRow(mapping.targets, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_target", () -> {
                    mapping.targets.add("");
                    rebuild();
                })
            );

            // ── Exclude ───────────────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.exclude")
                )
            );
            for (int i = 0; i < mapping.exclude.size(); i++) {
                addEntry(new IdRow(mapping.exclude, i));
            }
            addEntry(
                new AddRow("gui.attributification.mappings.add_exclude", () -> {
                    mapping.exclude.add("");
                    rebuild();
                })
            );

            // ── Numbers & modes ───────────────────────────────────────────
            addEntry(
                new SectionRow(
                    Component.translatable("gui.attributification.mappings.tuning")
                )
            );
            addEntry(new NumberRow(EQUIVALENCE, v -> mapping.equivalence = v));
            addEntry(
                new NumberRow(
                    CONVERSION_EQUIVALENCE,
                    v -> mapping.conversionEquivalence = v
                )
            );
            addEntry(new NumberRow(SUBTRACT_VALUE, v -> mapping.subtractValue = v));
            addEntry(
                new WidgetRow(
                    "gui.attributification.mappings.mode",
                    width ->
                        CycleButton.<EditableMapping.Mode>builder(
                            EditableMapping.Mode::label
                        )
                            .withValues(EditableMapping.Mode.values())
                            .withInitialValue(mapping.mode)
                            .displayOnlyValue()
                            .withTooltip(mode -> Tooltip.create(mode.description()))
                            .create(
                                0,
                                0,
                                width,
                                WIDGET_H,
                                Component.translatable(
                                    "gui.attributification.mappings.mode"
                                ),
                                (btn, value) -> {
                                    mapping.mode = value;
                                    mapping.unknownMode = null;
                                }
                            )
                )
            );
            addEntry(
                new WidgetRow(
                    "gui.attributification.mappings.operation_conversion",
                    width ->
                        CycleButton.<EditableMapping.OpConversion>builder(
                            EditableMapping.OpConversion::label
                        )
                            .withValues(EditableMapping.OpConversion.values())
                            .withInitialValue(mapping.operationConversion)
                            .displayOnlyValue()
                            .withTooltip(op -> Tooltip.create(
                                Component.translatable(
                                    "gui.attributification.mappings.operationConversion.desc"
                                )
                            ))
                            .create(
                                0,
                                0,
                                width,
                                WIDGET_H,
                                Component.translatable(
                                    "gui.attributification.mappings.operation_conversion"
                                ),
                                (btn, value) -> {
                                    mapping.operationConversion = value;
                                    mapping.unknownOperation = null;
                                }
                            )
                )
            );

            setScrollAmount(scroll);
            revalidate();
        }
    }

    // ── Rows ──────────────────────────────────────────────────────────────

    private abstract static class Row extends ContainerObjectSelectionList.Entry<Row> {}

    /^* A non-interactive section heading. ^/
    private class SectionRow extends Row {

        private final Component label;

        SectionRow(Component label) {
            this.label = label.copy().withStyle(ChatFormatting.YELLOW);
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
            // Sits at the bottom of its row so it reads as a header for what follows.
            ctx.drawString(
                font,
                label,
                x,
                y + entryHeight - 11,
                0xFFFFFFFF
            );
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of();
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(
                new NarratableEntry() {
                    @Override
                    public NarrationPriority narrationPriority() {
                        return NarrationPriority.HOVERED;
                    }

                    @Override
                    public void updateNarration(
                        NarrationElementOutput builder
                    ) {
                        builder.add(NarratedElementType.TITLE, label);
                    }
                }
            );
        }
    }

    /^*
     * One attribute ID: a text field, a search button, and a remove button.
     * The field writes into {@code list[index]} directly — no rebuild — so
     * typing never loses focus.  A malformed ID turns red, an ID no attribute
     * has turns yellow.
     ^/
    private class IdRow extends Row {

        private final List<String> backing;
        private final int index;
        private final EditBox field;
        private final Button searchBtn;
        private final Button removeBtn;

        IdRow(List<String> backing, int index) {
            this.backing = backing;
            this.index = index;

            field = new EditBox(
                font,
                0,
                0,
                100,
                WIDGET_H,
                Component.translatable("gui.attributification.mappings.attribute_id")
            );
            field.setMaxLength(256);
            field.setValue(backing.get(index));
            //? if >=1.20.2 {
            field.moveCursorToStart(false);
            //?} else {
            /^field.moveCursorToStart();
            ^///?}
            field.setHint(
                Component.translatable(
                    "gui.attributification.mappings.attribute_id"
                ).withStyle(ChatFormatting.DARK_GRAY)
            );
            field.setResponder(value -> {
                if (index < backing.size()) backing.set(index, value.trim());
                refreshState();
                revalidate();
            });

            searchBtn = Button.builder(
                Component.translatable("gui.attributification.mappings.search_btn"),
                b ->
                    minecraft.setScreen(
                        new AttributeSearchScreen(
                            MappingEntryScreen.this,
                            selected -> {
                                if (index < backing.size()) {
                                    backing.set(index, selected);
                                }
                                field.setValue(selected);
                                //? if >=1.20.2 {
                                field.moveCursorToStart(false);
                                //?} else {
                                /^field.moveCursorToStart();
                                ^///?}
                                refreshState();
                            }
                        )
                    )
            )
                .width(SEARCH_W)
                .tooltip(
                    Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.search_tooltip"
                        )
                    )
                )
                .createNarration(
                    message -> Component.translatable(
                        "gui.attributification.mappings.search_tooltip"
                    )
                )
                .build();

            removeBtn = Button.builder(
                Component.translatable(
                    "gui.attributification.mappings.remove_btn"
                ).withStyle(ChatFormatting.RED),
                b -> {
                    if (index < backing.size()) {
                        backing.remove(index);
                        MappingEntryScreen.this.list.rebuild();
                    }
                }
            )
                .width(REMOVE_W)
                .tooltip(
                    Tooltip.create(
                        Component.translatable(
                            "gui.attributification.mappings.remove_id"
                        )
                    )
                )
                .createNarration(
                    message -> Component.translatable(
                        "gui.attributification.mappings.remove_id"
                    )
                )
                .build();

            idRows.add(this);
            refreshState();
        }

        /^* Colours the field by what the server would make of the ID. ^/
        void refreshState() {
            EditableMapping.IdState state = EditableMapping.idState(
                field.getValue(),
                MappingsScreen.knownAttributes()
            );
            switch (state) {
                case INVALID -> {
                    field.setTextColor(INVALID_COLOR);
                    field.setTooltip(Tooltip.create(
                        Component.translatable("gui.attributification.mappings.id_invalid")
                    ));
                }
                case UNKNOWN -> {
                    field.setTextColor(UNKNOWN_COLOR);
                    field.setTooltip(Tooltip.create(
                        Component.translatable("gui.attributification.mappings.id_unknown")
                    ));
                }
                default -> {
                    field.setTextColor(TEXT_COLOR);
                    field.setTooltip(null);
                }
            }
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
            int top = y + (entryHeight - WIDGET_H) / 2;
            int right = x + entryWidth;

            removeBtn.setPosition(right - REMOVE_W, top);
            searchBtn.setPosition(right - REMOVE_W - 4 - SEARCH_W, top);

            int fieldW = Math.max(
                40,
                entryWidth - REMOVE_W - SEARCH_W - 8
            );
            field.setPosition(x, top);
            field.setWidth(fieldW);

            field.render(ctx, mouseX, mouseY, delta);
            searchBtn.render(ctx, mouseX, mouseY, delta);
            removeBtn.render(ctx, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(field, searchBtn, removeBtn);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(field, searchBtn, removeBtn);
        }
    }

    /^* A single full-width "add another" button. ^/
    private class AddRow extends Row {

        private final Button button;

        AddRow(String labelKey, Runnable action) {
            button = Button.builder(
                Component.translatable(labelKey),
                b -> action.run()
            ).build();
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
            button.setPosition(x, y + (entryHeight - WIDGET_H) / 2);
            button.setWidth(entryWidth);
            button.render(ctx, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(button);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(button);
        }
    }

    /^*
     * Label on the left, widget on the right.  The widget starts after the
     * widest label in the screen, so text and controls never overlap.
     ^/
    private class WidgetRow extends Row {

        private final Component label;
        private final net.minecraft.client.gui.components.AbstractWidget widget;

        WidgetRow(
            String labelKey,
            java.util.function.IntFunction<
                net.minecraft.client.gui.components.AbstractWidget
            > factory
        ) {
            this.label = Component.translatable(labelKey);
            this.widget = factory.apply(120);
        }

        /^* Width available to the control once the label column is reserved. ^/
        private int widgetWidth(int entryWidth) {
            return Math.max(60, entryWidth - labelColumnWidth - LABEL_GAP);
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
            int w = widgetWidth(entryWidth);
            int top = y + (entryHeight - WIDGET_H) / 2;

            ctx.drawString(
                font,
                label,
                x,
                y + (entryHeight - 9) / 2,
                0xFFCCCCCC
            );

            widget.setPosition(x + entryWidth - w, top);
            widget.setWidth(w);
            widget.render(ctx, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(widget);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(widget);
        }
    }

    /^*
     * A label and a numeric text field.  Empty, malformed and non-finite text
     * is invalid (never read as 0): the field turns red and Done is blocked.
     ^/
    private class NumberRow extends Row {

        private final String key;
        private final Component label;
        private final EditBox field;

        NumberRow(String labelKey, Consumer<Double> setter) {
            this.key = labelKey;
            this.label = Component.translatable(labelKey);
            field = new EditBox(
                font,
                0,
                0,
                80,
                WIDGET_H,
                Component.translatable(labelKey)
            );
            field.setMaxLength(32);
            field.setValue(numberText.getOrDefault(labelKey, ""));
            //? if >=1.20.2 {
            field.moveCursorToStart(false);
            //?} else {
            /^field.moveCursorToStart();
            ^///?}
            field.setResponder(value -> {
                numberText.put(key, value);
                Double parsed = EditableMapping.parseNumber(value);
                if (parsed != null) setter.accept(parsed);
                revalidate();
            });
            numberRows.add(this);
        }

        void setError(Component error) {
            field.setTextColor(error == null ? TEXT_COLOR : INVALID_COLOR);
            field.setTooltip(error == null ? null : Tooltip.create(error));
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
            int w = Math.max(60, entryWidth - labelColumnWidth - LABEL_GAP);
            int top = y + (entryHeight - WIDGET_H) / 2;

            ctx.drawString(
                font,
                label,
                x,
                y + (entryHeight - 9) / 2,
                0xFFCCCCCC
            );

            field.setPosition(x + entryWidth - w, top);
            field.setWidth(w);
            field.render(ctx, mouseX, mouseY, delta);
        }

        @Override
        public List<? extends GuiEventListener> children() {
            return List.of(field);
        }

        @Override
        public List<? extends NarratableEntry> narratables() {
            return List.of(field);
        }
    }
}
*///?}
