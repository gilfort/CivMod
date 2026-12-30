package com.gilfort.civmod.client.gui;

import java.util.List;

import com.gilfort.civmod.menu.JobBlockTab;
import com.gilfort.civmod.menu.StudyMaterialsTab;
import com.gilfort.civmod.menu.StudyMaterialsTabData;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The "Materials" tab of a Researcher's desk in the {@link JobBlockScreen}; the client side of {@link StudyMaterialsTab}:
 * one row per material in an inset list with its item, name and switch state. A left click on a row switches the material.
 * The list scrolls (mouse wheel, scrollbar).
 */
final class StudyMaterialsTabView implements JobBlockTabView {

    /** Top of the list inset (panel coordinates). */
    private static final int LIST_Y = 22;
    /** Height of a row: an item and a gap. */
    private static final int ROW_HEIGHT = 18;
    private static final int ICON_SIZE = 16;
    /** Gap between icon, name, state and scrollbar. */
    private static final int GAP = 4;

    private final JobBlockScreen screen;
    private final StudyMaterialsTab materials;
    private final ListScroller scroller;

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    StudyMaterialsTabView(JobBlockScreen screen, StudyMaterialsTab tab) {
        this.screen = screen;
        this.materials = tab;
        this.scroller = new ListScroller(screen);
    }

    private List<StudyMaterialsTabData.Row> rows() {
        return materials.data().get().rows();
    }

    private static int rowsY() {
        return LIST_Y + CivGui.INSET_PADDING;
    }

    private static int rowsX() {
        return CivGui.PADDING + CivGui.INSET_PADDING;
    }

    private int visible() {
        return Math.max(1, (screen.panelHeight() - CivGui.PADDING - rowsY() - CivGui.INSET_PADDING) / ROW_HEIGHT);
    }

    private int maxOffset() {
        return Math.max(0, rows().size() - visible());
    }

    private int scrollbarX() {
        return screen.panelWidth() - rowsX() - CivGui.SCROLLBAR_WIDTH;
    }

    /** Right edge of the rows: left of the scrollbar while the list scrolls. */
    private int rowsRight() {
        return maxOffset() > 0 ? scrollbarX() - GAP : screen.panelWidth() - rowsX();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, JobBlockTab shown) {
        CivGui.inset(graphics, screen.left() + CivGui.PADDING, screen.top() + LIST_Y, screen.panelWidth() - 2 * CivGui.PADDING,
                screen.panelHeight() - LIST_Y - CivGui.PADDING);
    }

    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        List<StudyMaterialsTabData.Row> rows = rows();
        int offset = scroller.offset(maxOffset());
        scroller.extract(graphics, scrollbarX(), rowsY(), visible() * ROW_HEIGHT, maxOffset());
        for (int row = 0; row < Math.min(visible(), rows.size() - offset); row++) {
            StudyMaterialsTabData.Row entry = rows.get(offset + row);
            ItemStack stack = new ItemStack(entry.item());
            int y = rowsY() + row * ROW_HEIGHT;
            int textY = y + (ICON_SIZE - font.lineHeight) / 2 + 1;
            graphics.item(stack, rowsX(), y);
            Component state = Component.translatable(entry.on() ? "civmod.gui.materials.on" : "civmod.gui.materials.off");
            int stateX = rowsRight() - font.width(state);
            graphics.text(font, state, stateX, textY, entry.on() ? CivGui.LABEL_COLOR : CivGui.HINT_COLOR, false);
            int nameX = rowsX() + ICON_SIZE + GAP;
            graphics.text(font, CivGui.fit(font, stack.getHoverName(), stateX - GAP - nameX), nameX, textY,
                    entry.on() ? CivGui.LABEL_COLOR : CivGui.HINT_COLOR, false);
        }
    }

    @Override
    public void onTabChanged() {
        scroller.release();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        if (mouseClickedReadOnly(event)) {
            return true;
        }
        double x = event.x() - screen.left();
        double y = event.y() - screen.top() - rowsY();
        if (x < rowsX() || x >= rowsRight() || y < 0 || y >= visible() * ROW_HEIGHT) {
            return false;
        }
        int row = scroller.offset(maxOffset()) + (int) y / ROW_HEIGHT;
        if (row >= rows().size()) {
            return false;
        }
        screen.clickMenuButton(materials.switchButtonId(row, !rows().get(row).on()));
        screen.clickSound();
        return true;
    }

    /** The scrollbar; switching a material is a change. */
    @Override
    public boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), scrollbarX(), rowsY(), visible() * ROW_HEIGHT, maxOffset());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return scroller.wheel(scrollY, maxOffset());
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event) {
        return scroller.drag(event.y(), rowsY(), visible() * ROW_HEIGHT, maxOffset());
    }

    @Override
    public boolean mouseReleased() {
        return scroller.release();
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        return List.of(Component.translatable("civmod.gui.materials.help.switch"),
                Component.translatable("civmod.gui.materials.help.off"));
    }
}
