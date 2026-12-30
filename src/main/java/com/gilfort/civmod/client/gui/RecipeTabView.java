package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.menu.RecipeTerminal;
import com.gilfort.civmod.menu.SettlerMenu;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.cursor.CursorTypes;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * The recipe tab of a Clerk's settler window (vault {@code Jobs/Clerk.md}, recipe tab): a scrolling list of the producing
 * JobBlocks. A click asks the server for that block's Patterns window ({@link RecipeTerminal.Open}); unloaded blocks and,
 * outside the Clerk's shift, all of them are grey.
 */
public final class RecipeTabView {

    private static final int TITLE_Y = 20;
    private static final int LIST_Y = 32;
    private static final int ROW_HEIGHT = 22;
    private static final int ICON = 16;
    private static final int TEXT_X = CivGui.PADDING + ICON + 4;
    private static final int HOVER_TINT = 0x40FFFFFF;

    private final SettlerScreen screen;
    private final SettlerMenu menu;
    private final ListScroller scroller;

    RecipeTabView(SettlerScreen screen, SettlerMenu menu) {
        this.screen = screen;
        this.menu = menu;
        this.scroller = new ListScroller(screen);
    }

    /**
     * Client handler of {@link RecipeTerminal.Sync}: updates the open settler window's recipe tab.
     *
     * @param payload the payload
     * @param context the payload context
     */
    public static void handle(RecipeTerminal.Sync payload, IPayloadContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !(minecraft.player.containerMenu instanceof SettlerMenu open)) {
            return;
        }
        if (payload.applyTo(open) && minecraft.gui.screen() instanceof SettlerScreen settler) {
            // The tab came or went with the upgrade.
            settler.rebuild();
        }
    }

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    private boolean isActive() {
        return menu.getActiveTab() == SettlerMenu.TAB_RECIPES;
    }

    /** Back to the top of the list. */
    void reset() {
        scroller.reset();
    }

    private List<RecipeTerminal.Row> rows() {
        return menu.recipes().state().rows();
    }

    private static int visibleRows() {
        return (SettlerMenu.IMAGE_HEIGHT - LIST_Y - CivGui.PADDING) / ROW_HEIGHT;
    }

    private int maxOffset() {
        return Math.max(0, rows().size() - visibleRows());
    }

    private static int scrollbarX() {
        return SettlerMenu.IMAGE_WIDTH - CivGui.PADDING - CivGui.SCROLLBAR_WIDTH;
    }

    private static int listHeight() {
        return visibleRows() * ROW_HEIGHT;
    }

    private static int rowWidth() {
        return scrollbarX() - CivGui.PADDING - 2;
    }

    /** The index of the row under the mouse (absolute coordinates), -1 for none. */
    private int rowAt(double mouseX, double mouseY) {
        double x = mouseX - screen.left();
        double y = mouseY - screen.top() - LIST_Y;
        if (x < CivGui.PADDING || x >= CivGui.PADDING + rowWidth() || y < 0 || y >= listHeight()) {
            return -1;
        }
        int index = scroller.offset(maxOffset()) + (int) (y / ROW_HEIGHT);
        return index < rows().size() ? index : -1;
    }

    private boolean opens(RecipeTerminal.Row row) {
        return menu.recipes().state().onShift() && row.loaded();
    }

    /** Draws the title or why the list is closed, then the rows (panel coordinates). */
    void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        Font font = font();
        boolean onShift = menu.recipes().state().onShift();
        graphics.text(font, Component.translatable(onShift ? "civmod.gui.recipes.title" : "civmod.gui.storage.closed"), CivGui.PADDING,
                TITLE_Y, CivGui.LABEL_COLOR, false);
        if (rows().isEmpty()) {
            graphics.text(font, Component.translatable("civmod.gui.recipes.empty"), CivGui.PADDING, LIST_Y, CivGui.HINT_COLOR, false);
            return;
        }
        int first = scroller.offset(maxOffset());
        int hovered = rowAt(mouseX, mouseY);
        for (int i = first; i < Math.min(rows().size(), first + visibleRows()); i++) {
            extractRow(graphics, rows().get(i), LIST_Y + (i - first) * ROW_HEIGHT, i == hovered);
        }
        scroller.extract(graphics, scrollbarX(), LIST_Y, listHeight(), maxOffset());
    }

    private void extractRow(GuiGraphicsExtractor graphics, RecipeTerminal.Row row, int y, boolean hovered) {
        Font font = font();
        if (hovered && opens(row)) {
            graphics.fill(CivGui.PADDING, y, CivGui.PADDING + rowWidth(), y + ROW_HEIGHT - 1, HOVER_TINT);
            graphics.requestCursor(CursorTypes.POINTING_HAND);
        }
        graphics.item(row.job().icon(), CivGui.PADDING, y + 2);
        int width = scrollbarX() - TEXT_X - 2;
        BlockPos pos = row.pos();
        graphics.text(font, CivGui.fit(font, Component.translatable("civmod.gui.recipes.row", row.job().displayName(), row.level()), width),
                TEXT_X, y + 2, row.loaded() ? CivGui.LABEL_COLOR : CivGui.HINT_COLOR, false);
        Component place = Component.translatable(row.loaded() ? "civmod.gui.recipes.pos" : "civmod.gui.recipes.unloaded", pos.toShortString());
        graphics.text(font, CivGui.fit(font, place, width), TEXT_X, y + 12, CivGui.HINT_COLOR, false);
        if (!opens(row)) {
            CivGui.greyOut(graphics, CivGui.PADDING, y, rowWidth(), ROW_HEIGHT - 1);
        }
    }

    boolean mouseClicked(MouseButtonEvent event) {
        if (!isActive() || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (scroller.press(event.x(), event.y(), scrollbarX(), LIST_Y, listHeight(), maxOffset())) {
            return true;
        }
        int index = rowAt(event.x(), event.y());
        if (index < 0 || !opens(rows().get(index))) {
            return false;
        }
        screen.clickSound();
        ClientPacketDistributor.sendToServer(new RecipeTerminal.Open(menu.containerId, rows().get(index).pos()));
        return true;
    }

    boolean mouseScrolled(double scrollY) {
        return isActive() && scroller.wheel(scrollY, maxOffset());
    }

    boolean mouseDragged(MouseButtonEvent event) {
        return isActive() && scroller.drag(event.y(), LIST_Y, listHeight(), maxOffset());
    }

    boolean mouseReleased() {
        return scroller.release();
    }
}
