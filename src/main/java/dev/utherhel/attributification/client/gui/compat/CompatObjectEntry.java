package dev.utherhel.attributification.client.gui.compat;

//? if >=1.20.5 {
import net.minecraft.client.gui.components.ObjectSelectionList;
//? if >=26.1 {
/*import net.minecraft.client.gui.GuiGraphicsExtractor;
*///?} else {
import net.minecraft.client.gui.GuiGraphics;
//?}
//? if >=1.21.9 {
/*import net.minecraft.client.input.MouseButtonEvent;
*///?}

/**
 * {@link ObjectSelectionList.Entry} with one render and click signature for all versions.
 * {@code x}/{@code y}/{@code width}/{@code height} are the row's content area.
 */
public abstract class CompatObjectEntry<E extends CompatObjectEntry<E>> extends ObjectSelectionList.Entry<E> {

    protected abstract void renderEntry(
        GuiGfx gfx, int x, int y, int width, int height, int mouseX, int mouseY, boolean hovered, float delta
    );

    /** One mouse click on a row, in whichever form the version delivers it. */
    public static final class Click {
        //? if >=1.21.9 {
        /*private final MouseButtonEvent event;
        private final boolean doubleClick;

        private Click(MouseButtonEvent event, boolean doubleClick) {
            this.event = event;
            this.doubleClick = doubleClick;
        }

        public double x() {
            return event.x();
        }

        public double y() {
            return event.y();
        }

        public int button() {
            return event.button();
        }
        *///?} else {
        private final double x;
        private final double y;
        private final int button;

        private Click(double x, double y, int button) {
            this.x = x;
            this.y = y;
            this.button = button;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public int button() {
            return button;
        }
        //?}
    }

    /** Handles a click on the row; the default keeps the vanilla behaviour. */
    protected boolean onClick(Click click) {
        return vanillaClick(click);
    }

    //? if >=26.1 {
    /*@Override
    public final void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float delta) {
        renderEntry(new GuiGfx(g), getContentX(), getContentY(), getContentWidth(), getContentHeight(),
            mouseX, mouseY, hovered, delta);
    }
    *///?} else if >=1.21.9 {
    /*@Override
    public final void renderContent(GuiGraphics g, int mouseX, int mouseY, boolean hovered, float delta) {
        renderEntry(new GuiGfx(g), getContentX(), getContentY(), getContentWidth(), getContentHeight(),
            mouseX, mouseY, hovered, delta);
    }
    *///?} else {
    @Override
    public final void render(GuiGraphics g, int index, int y, int x, int width, int height,
                             int mouseX, int mouseY, boolean hovered, float delta) {
        renderEntry(new GuiGfx(g), x, y, width, height, mouseX, mouseY, hovered, delta);
    }
    //?}

    //? if >=1.21.9 {
    /*@Override
    public final boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return onClick(new Click(event, doubleClick));
    }

    /^* The vanilla handling of the click passed to {@link #onClick}. ^/
    protected final boolean vanillaClick(Click click) {
        return super.mouseClicked(click.event, click.doubleClick);
    }
    *///?} else {
    @Override
    public final boolean mouseClicked(double mouseX, double mouseY, int button) {
        return onClick(new Click(mouseX, mouseY, button));
    }

    /** The vanilla handling of the click passed to {@link #onClick}. */
    protected final boolean vanillaClick(Click click) {
        return super.mouseClicked(click.x, click.y, click.button);
    }
    //?}
}
//?}
