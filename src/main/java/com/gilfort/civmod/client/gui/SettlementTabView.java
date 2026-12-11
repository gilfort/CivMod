package com.gilfort.civmod.client.gui;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.SettlementTabData;
import com.gilfort.civmod.settlement.SettlementColors;
import com.gilfort.civmod.settlement.SettlementNaming;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The Settlement tab of the Administrator window (vault {@code Jobs/Administrator.md}): the numbers of the settlement, a field to
 * rename it, the colours to choose from and a button that makes every waiting settler check again. It asks the server for the
 * numbers each time the tab is selected; the name and the colour shown are the ones the server answered with.
 */
final class SettlementTabView {

    /** Y of the first line (panel coordinates). */
    private static final int TOP = 22;
    private static final int LINE_HEIGHT = 11;
    private static final int NAME_LABEL_Y = 52;
    private static final int NAME_BOX_Y = 63;
    private static final int FIELD_HEIGHT = 18;
    private static final int RENAME_WIDTH = 54;
    private static final int COLOUR_LABEL_Y = 92;
    private static final int SWATCH_Y = 103;
    private static final int SWATCH_SIZE = 15;
    private static final int SWATCH_GAP = 2;
    private static final int SWATCHES_PER_ROW = 10;
    private static final int BUTTON_HEIGHT = 20;
    private static final int OUTLINE_COLOR = 0xFFFFFFFF;
    private static final int SWATCH_FRAME = 0xFF000000;

    private final AdministratorScreen screen;
    private final AdministratorMenu menu;
    private @Nullable EditBox nameBox;
    /** What was typed but not sent yet; kept over a rebuild of the screen. */
    private String typed = "";
    private int panelHeight;
    /** The name the server last answered with, to tell a new answer from a rebuild. */
    private @Nullable String shownName;

    /**
     * @param screen the screen the tab is drawn on
     * @param menu   its menu
     */
    SettlementTabView(AdministratorScreen screen, AdministratorMenu menu) {
        this.screen = screen;
        this.menu = menu;
    }

    /** The tab was selected: ask for the numbers as they are now. */
    void open() {
        ClientPacketDistributor.sendToServer(new SettlementTabData.Request(menu.containerId));
    }

    /**
     * Lays out the field and the buttons; call whenever the screen is laid out.
     *
     * @param width  the panel width
     * @param height the panel height
     */
    void init(int width, int height) {
        panelHeight = height;
        Optional<SettlementTabData.Report> report = menu.settlementTab().shown();
        String name = report.map(SettlementTabData.Report::name).orElse("");
        if (!name.equals(shownName)) {
            shownName = name;
            typed = name;
        }
        int boxWidth = width - 3 * CivGui.PADDING - RENAME_WIDTH;
        EditBox box = screen.addTabWidget(AdministratorMenu.TAB_SETTLEMENT, new EditBox(screen.getFont(), screen.left() + CivGui.PADDING,
                screen.top() + NAME_BOX_Y, boxWidth, FIELD_HEIGHT, Component.translatable("civmod.gui.administrator.settlement.name")));
        box.setMaxLength(SettlementNaming.MAX_LENGTH);
        box.setValue(typed);
        box.setResponder(text -> typed = text);
        nameBox = box;
        Button rename = Button.builder(Component.translatable("civmod.gui.administrator.settlement.rename"), pressed -> rename())
                .bounds(screen.left() + width - CivGui.PADDING - RENAME_WIDTH, screen.top() + NAME_BOX_Y, RENAME_WIDTH, FIELD_HEIGHT).build();
        screen.addTabWidget(AdministratorMenu.TAB_SETTLEMENT, rename);
        Button tryAgain = Button.builder(Component.translatable("civmod.gui.administrator.settlement.try_again"), pressed -> tryAgain())
                .bounds(screen.left() + CivGui.PADDING, screen.top() + height - CivGui.PADDING - BUTTON_HEIGHT,
                        width - 2 * CivGui.PADDING, BUTTON_HEIGHT).build();
        screen.addTabWidget(AdministratorMenu.TAB_SETTLEMENT, tryAgain);
    }

    private void rename() {
        ClientPacketDistributor.sendToServer(new SettlementTabData.Rename(menu.containerId, typed));
    }

    private void tryAgain() {
        ClientPacketDistributor.sendToServer(new SettlementTabData.TryAgain(menu.containerId));
    }

    /**
     * Draws the numbers, the labels and the colours (panel coordinates).
     *
     * @param graphics the graphics extractor
     */
    void extractLabels(GuiGraphicsExtractor graphics) {
        var font = screen.getFont();
        menu.settlementTab().shown().ifPresent(report -> {
            graphics.text(font, Component.translatable("civmod.gui.administrator.settlement.settlers", report.settlers(), report.children()),
                    CivGui.PADDING, TOP, CivGui.LABEL_COLOR, false);
            graphics.text(font, Component.translatable("civmod.gui.administrator.settlement.history", report.births(), report.deaths()),
                    CivGui.PADDING, TOP + LINE_HEIGHT, CivGui.LABEL_COLOR, false);
            if (report.retried() != SettlementTabData.NOT_ASKED) {
                Component retried = Component.translatable("civmod.gui.administrator.settlement.retried", report.retried());
                graphics.text(font, retried, CivGui.PADDING, panelHeight - CivGui.PADDING - BUTTON_HEIGHT - LINE_HEIGHT,
                        CivGui.HINT_COLOR, false);
            }
        });
        graphics.text(font, Component.translatable("civmod.gui.administrator.settlement.name"), CivGui.PADDING, NAME_LABEL_Y,
                CivGui.LABEL_COLOR, false);
        graphics.text(font, Component.translatable("civmod.gui.administrator.settlement.colour"), CivGui.PADDING, COLOUR_LABEL_Y,
                CivGui.LABEL_COLOR, false);
        extractSwatches(graphics);
    }

    private void extractSwatches(GuiGraphicsExtractor graphics) {
        int chosen = menu.settlementTab().shown().map(SettlementTabData.Report::color).orElse(-1);
        List<Integer> colours = SettlementColors.selectable();
        for (int i = 0; i < colours.size(); i++) {
            int x = swatchX(i);
            int y = swatchY(i);
            graphics.fill(x - 1, y - 1, x + SWATCH_SIZE + 1, y + SWATCH_SIZE + 1, SWATCH_FRAME);
            graphics.fill(x, y, x + SWATCH_SIZE, y + SWATCH_SIZE, 0xFF000000 | colours.get(i));
            if (colours.get(i) == chosen) {
                graphics.outline(x - 2, y - 2, SWATCH_SIZE + 4, SWATCH_SIZE + 4, OUTLINE_COLOR);
            }
        }
    }

    private static int swatchX(int index) {
        return CivGui.PADDING + 2 + index % SWATCHES_PER_ROW * (SWATCH_SIZE + SWATCH_GAP);
    }

    private static int swatchY(int index) {
        return SWATCH_Y + 2 + index / SWATCHES_PER_ROW * (SWATCH_SIZE + SWATCH_GAP);
    }

    private boolean isActive() {
        return menu.getActiveTab() == AdministratorMenu.TAB_SETTLEMENT;
    }

    boolean mouseClicked(MouseButtonEvent event) {
        if (!isActive() || event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        double x = event.x() - screen.left();
        double y = event.y() - screen.top();
        List<Integer> colours = SettlementColors.selectable();
        for (int i = 0; i < colours.size(); i++) {
            if (x >= swatchX(i) && x < swatchX(i) + SWATCH_SIZE && y >= swatchY(i) && y < swatchY(i) + SWATCH_SIZE) {
                screen.clickSound();
                ClientPacketDistributor.sendToServer(new SettlementTabData.Recolor(menu.containerId, colours.get(i)));
                return true;
            }
        }
        return false;
    }

    /** Enter in the name field renames, like the button. Other keys go to the field, so none of them closes the window. */
    boolean keyPressed(KeyEvent event) {
        if (!isActive() || nameBox == null || !nameBox.isFocused()) {
            return false;
        }
        if (event.isConfirmation()) {
            rename();
            return true;
        }
        return CivGui.typeInto(nameBox, event);
    }
}
