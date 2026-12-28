package com.gilfort.civmod.client.gui;

import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockTab;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * The "Storage" tab of a Pantry in the {@link JobBlockScreen}: the label of the till, left of its slot.
 *
 * @param font the screen's font
 */
record TillLabelView(Font font) implements JobBlockTabView {

    /** Pixels of space between the label and the slot. */
    private static final int LABEL_GAP = 5;
    /** The label's text sits in the middle of the 16 pixel slot. */
    private static final int LABEL_DOWN = 4;

    @Override
    public void extractLabels(GuiGraphicsExtractor graphics, JobBlockTab tab, int mouseX, int mouseY) {
        Component label = Component.translatable("civmod.gui.job_block.till");
        graphics.text(font, label, JobBlockMenu.TILL_X - LABEL_GAP - font.width(label), JobBlockMenu.TILL_Y + LABEL_DOWN,
                CivGui.LABEL_COLOR, false);
    }
}
