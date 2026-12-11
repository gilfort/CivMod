package com.gilfort.civmod.client.gui;

import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.SettlementEntry;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The Chronicle tab of the Administrator window (vault {@code Systems/Chronicle.md}): the Settlement Chronicle, the newest line on
 * top, each with its settlement day. It asks the server for the first page when the window is laid out; while there are older
 * lines, a button under the list asks for the next page.
 */
final class SettlementChronicleTabView {

    /** Y of the first line (panel coordinates). */
    private static final int TOP = 22;
    private static final int BUTTON_HEIGHT = 20;
    /** Space between the list and the button under it. */
    private static final int BUTTON_GAP = 4;

    private final AdministratorScreen screen;
    private final AdministratorMenu menu;
    private final ScrollText page;
    /** Whether the first page was asked for. */
    private boolean asked;

    /**
     * @param screen the screen the tab is drawn on
     * @param menu   its menu
     */
    SettlementChronicleTabView(AdministratorScreen screen, AdministratorMenu menu) {
        this.screen = screen;
        this.menu = menu;
        this.page = new ScrollText(new ListScroller(screen));
    }

    /**
     * Lays out the lines received so far and the button; call whenever the screen is laid out.
     *
     * @param width  the panel width
     * @param height the panel height
     */
    void init(int width, int height) {
        if (!asked) {
            asked = true;
            ask(ChronicleTabData.NEWEST);
        }
        ChronicleTabData chronicle = menu.chronicle();
        int bottom = height - CivGui.PADDING;
        if (chronicle.older() > 0) {
            bottom -= BUTTON_HEIGHT;
            screen.addTabWidget(AdministratorMenu.TAB_CHRONICLE, Button.builder(Component.translatable("civmod.gui.administrator.load_more"), button -> {
                button.active = false;
                ask(chronicle.older());
            }).bounds(screen.left() + CivGui.PADDING, screen.top() + bottom, width - 2 * CivGui.PADDING, BUTTON_HEIGHT).build());
            bottom -= BUTTON_GAP;
        }
        page.layout(width, TOP, bottom);
        if (chronicle.loaded() && chronicle.lines().isEmpty()) {
            page.add(Component.translatable("civmod.gui.administrator.chronicle.empty"), CivGui.HINT_COLOR);
        }
        chronicle.lines().forEach(entry -> page.add(line(entry), CivGui.LABEL_COLOR));
    }

    private void ask(int before) {
        ClientPacketDistributor.sendToServer(new ChronicleTabData.Request(menu.containerId, before));
    }

    /** The day and the words of a line; the words are empty for a type that is not registered any more. */
    private static Component line(SettlementEntry entry) {
        Component text = ModSettlementEntryTypes.REGISTRY.getOptional(entry.type()).map(type -> type.text().apply(entry.params()))
                .orElse(Component.empty());
        return Component.translatable("civmod.gui.chronicle.entry", entry.day(), text);
    }

    /** Back to the newest line. */
    void reset() {
        page.reset();
    }

    /**
     * Draws the list (panel coordinates).
     *
     * @param graphics the graphics extractor
     */
    void extractLabels(GuiGraphicsExtractor graphics) {
        page.extract(graphics, 0, 0);
    }

    private boolean isActive() {
        return menu.getActiveTab() == AdministratorMenu.TAB_CHRONICLE;
    }

    boolean mouseClicked(MouseButtonEvent event) {
        return isActive() && page.mouseClicked(event);
    }

    boolean mouseScrolled(double scrollY) {
        return isActive() && page.mouseScrolled(scrollY);
    }

    boolean mouseDragged(MouseButtonEvent event) {
        return isActive() && page.mouseDragged(event);
    }

    boolean mouseReleased() {
        return page.mouseReleased();
    }
}
