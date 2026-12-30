package com.gilfort.civmod.client.gui;

import java.util.OptionalInt;
import java.util.function.IntSupplier;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * The inset list of a {@link JobBlockTabView}: it reaches from a top edge to the bottom of the panel, shows as many rows of
 * one height as fit and scrolls (mouse wheel, scrollbar at the inset's right edge). The view draws the rows.
 */
final class InsetList {

    private final JobBlockScreen screen;
    private final ListScroller scroller;
    private final int listY;
    private final int rowHeight;
    private final IntSupplier rows;

    /**
     * @param screen    the screen showing the list
     * @param listY     the top of the inset (panel coordinates)
     * @param rowHeight the height of a row
     * @param rows      how many rows the list has
     */
    InsetList(JobBlockScreen screen, int listY, int rowHeight, IntSupplier rows) {
        this.screen = screen;
        this.scroller = new ListScroller(screen);
        this.listY = listY;
        this.rowHeight = rowHeight;
        this.rows = rows;
    }

    /** @return the top of the first row (panel coordinates) */
    int rowsY() {
        return listY + CivGui.INSET_PADDING;
    }

    /** @return how many rows fit the inset */
    int visible() {
        return Math.max(1, (screen.panelHeight() - CivGui.PADDING - rowsY() - CivGui.INSET_PADDING) / rowHeight);
    }

    /** @return the largest offset; above 0 the list scrolls */
    int maxOffset() {
        return Math.max(0, rows.getAsInt() - visible());
    }

    /** @return the first row shown */
    int offset() {
        return scroller.offset(maxOffset());
    }

    /** @return how many rows are drawn from {@link #offset} on */
    int shown() {
        return Math.min(visible(), rows.getAsInt() - offset());
    }

    /** @return the left edge of the scrollbar (panel coordinates) */
    int scrollbarX() {
        return screen.panelWidth() - CivGui.PADDING - CivGui.INSET_PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    /**
     * @param mouseY the mouse y position (absolute)
     * @return the index of the row at that height, empty outside the rows
     */
    OptionalInt rowAt(double mouseY) {
        double y = mouseY - screen.top() - rowsY();
        if (y < 0 || y >= visible() * rowHeight) {
            return OptionalInt.empty();
        }
        int row = offset() + (int) y / rowHeight;
        return row < rows.getAsInt() ? OptionalInt.of(row) : OptionalInt.empty();
    }

    /** Draws the inset (absolute coordinates). */
    void extractBackground(GuiGraphicsExtractor graphics) {
        CivGui.inset(graphics, screen.left() + CivGui.PADDING, screen.top() + listY, screen.panelWidth() - 2 * CivGui.PADDING,
                screen.panelHeight() - listY - CivGui.PADDING);
    }

    /** Draws the scrollbar if the list scrolls (panel coordinates). */
    void extractScrollbar(GuiGraphicsExtractor graphics) {
        scroller.extract(graphics, scrollbarX(), rowsY(), visible() * rowHeight, maxOffset());
    }

    /**
     * @param event a click
     * @return whether it was a left click on the scrollbar, which starts dragging it
     */
    boolean press(MouseButtonEvent event) {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), scrollbarX(), rowsY(), visible() * rowHeight, maxOffset());
    }

    /** As {@link ListScroller#wheel}. */
    boolean wheel(double scrollY) {
        return scroller.wheel(scrollY, maxOffset());
    }

    /** As {@link ListScroller#drag}. */
    boolean drag(MouseButtonEvent event) {
        return scroller.drag(event.y(), rowsY(), visible() * rowHeight, maxOffset());
    }

    /** As {@link ListScroller#release}. */
    boolean release() {
        return scroller.release();
    }
}
