package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.OptionalInt;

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
    private final InsetList list;

    /**
     * @param screen the screen showing the tab
     * @param tab    the tab
     */
    StudyMaterialsTabView(JobBlockScreen screen, StudyMaterialsTab tab) {
        this.screen = screen;
        this.materials = tab;
        this.list = new InsetList(screen, LIST_Y, ROW_HEIGHT, () -> rows().size());
    }

    private List<StudyMaterialsTabData.Row> rows() {
        return materials.data().get().rows();
    }

    private static int rowsX() {
        return CivGui.PADDING + CivGui.INSET_PADDING;
    }

    /** Right edge of the rows: left of the scrollbar while the list scrolls. */
    private int rowsRight() {
        return list.maxOffset() > 0 ? list.scrollbarX() - GAP : screen.panelWidth() - rowsX();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, JobBlockTab shown) {
        list.extractBackground(graphics);
    }

    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab shown, int mouseX, int mouseY) {
        Font font = screen.getFont();
        List<StudyMaterialsTabData.Row> rows = rows();
        int offset = list.offset();
        list.extractScrollbar(graphics);
        for (int row = 0; row < list.shown(); row++) {
            StudyMaterialsTabData.Row entry = rows.get(offset + row);
            ItemStack stack = new ItemStack(entry.item());
            int y = list.rowsY() + row * ROW_HEIGHT;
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
        list.release();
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
        OptionalInt row = list.rowAt(event.y());
        if (x < rowsX() || x >= rowsRight() || row.isEmpty()) {
            return false;
        }
        screen.clickMenuButton(materials.switchButtonId(row.getAsInt(), !rows().get(row.getAsInt()).on()));
        screen.clickSound();
        return true;
    }

    /** The scrollbar; switching a material is a change. */
    @Override
    public boolean mouseClickedReadOnly(MouseButtonEvent event) {
        return list.press(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        return list.wheel(scrollY);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event) {
        return list.drag(event);
    }

    @Override
    public boolean mouseReleased() {
        return list.release();
    }

    @Override
    public List<Component> helpLines(JobBlockTab shown) {
        return List.of(Component.translatable("civmod.gui.materials.help.switch"),
                Component.translatable("civmod.gui.materials.help.off"));
    }
}
