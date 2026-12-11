package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * Wrapped paragraphs of text in a panel that scroll (mouse wheel or scrollbar) when they are longer than their window. All places
 * are panel coordinates; the scrollbar stands at the right edge of the panel.
 */
final class ScrollText {

    private static final int LINE_HEIGHT = 10;
    /** Space between two paragraphs. */
    private static final int PARAGRAPH_GAP = 4;
    /** Gap between the text and the scrollbar. */
    private static final int SCROLLBAR_GAP = 4;

    private final ListScroller scroller;
    private final List<Line> lines = new ArrayList<>();
    /** Y of the next paragraph, from the first line. */
    private int end;
    private int panelWidth;
    private int top;
    private int bottom;

    /** One wrapped line of text. */
    private record Line(FormattedCharSequence text, int y, int color) {
    }

    /**
     * @param scroller the scroller of the panel the text is on
     */
    ScrollText(ListScroller scroller) {
        this.scroller = scroller;
    }

    /**
     * Empties the text and places its window; call whenever the screen is laid out. The scroll position stays.
     *
     * @param width        the panel width
     * @param windowTop    y of the first line
     * @param windowBottom the lower edge of the window
     */
    void layout(int width, int windowTop, int windowBottom) {
        panelWidth = width;
        top = windowTop;
        bottom = windowBottom;
        lines.clear();
        end = 0;
    }

    /**
     * @param paragraph a paragraph under the ones before it, wrapped to the panel
     * @param color     its colour
     */
    void add(Component paragraph, int color) {
        int textWidth = panelWidth - 2 * CivGui.PADDING - CivGui.SCROLLBAR_WIDTH - SCROLLBAR_GAP;
        for (FormattedCharSequence wrapped : Minecraft.getInstance().font.split(paragraph, textWidth)) {
            lines.add(new Line(wrapped, end, color));
            end += LINE_HEIGHT;
        }
        end += PARAGRAPH_GAP;
    }

    /** Back to the first line. */
    void reset() {
        scroller.reset();
    }

    /** Top edge of the window: a little above the first line. */
    private int viewTop() {
        return top - 2;
    }

    private int viewHeight() {
        return bottom - viewTop();
    }

    private int maxOffset() {
        return Math.max(0, end - PARAGRAPH_GAP - (bottom - top));
    }

    private int scrollbarX() {
        return panelWidth - CivGui.PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    /**
     * Draws the text and its scrollbar; what is scrolled out is clipped.
     *
     * @param graphics the graphics extractor
     * @param left     x of the panel's left edge in the graphics' coordinates (0 for a container screen's labels)
     * @param panelTop y of the panel's top edge in the graphics' coordinates
     */
    void extract(GuiGraphicsExtractor graphics, int left, int panelTop) {
        int offset = scroller.offset(maxOffset());
        graphics.enableScissor(left + CivGui.PADDING - 2, panelTop + viewTop(), left + scrollbarX() - SCROLLBAR_GAP / 2, panelTop + bottom);
        for (Line line : lines) {
            graphics.text(Minecraft.getInstance().font, line.text(), left + CivGui.PADDING, panelTop + top + line.y() - offset, line.color(), false);
        }
        graphics.disableScissor();
        scroller.extract(graphics, left + scrollbarX(), panelTop + viewTop(), viewHeight(), maxOffset());
    }

    boolean mouseClicked(MouseButtonEvent event) {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), scrollbarX(), viewTop(), viewHeight(), maxOffset());
    }

    boolean mouseScrolled(double scrollY) {
        return scroller.wheel(scrollY, maxOffset(), LINE_HEIGHT);
    }

    boolean mouseDragged(MouseButtonEvent event) {
        return scroller.drag(event.y(), viewTop(), viewHeight(), maxOffset());
    }

    boolean mouseReleased() {
        return scroller.release();
    }
}
