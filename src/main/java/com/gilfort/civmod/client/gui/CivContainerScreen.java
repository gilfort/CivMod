package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.menu.CivMenu;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

/**
 * Base class for all container screens of CivMod: vanilla-style panel in any size, optional tabs, slot backgrounds
 * for every active slot and widgets bound to tabs.
 * <p>
 * A window of a stranger ({@link CivMenu#isReadOnly}, spec #490) looks and acts read only, with no code in the subclass:
 * the founder is named above the panel ("Managed by ..."), every widget is inactive, the slots that are not the player's own
 * inventory (and the areas a subclass names in {@link #readOnlyAreas}) are greyed out, and a click on them or a shift-click
 * is not sent. The server refuses the same actions, whatever this screen does. A subclass that handles clicks itself checks
 * {@link CivMenu#isReadOnly} before it acts.
 *
 * @param <T> the menu type
 */
public abstract class CivContainerScreen<T extends CivMenu> extends AbstractContainerScreen<T> {

    /** Pixels between the "Managed by ..." line and the tab row below it. */
    private static final int READ_ONLY_GAP = 3;

    private final List<TabBar.Tab> tabs;
    private final List<TabWidget> tabWidgets = new ArrayList<>();
    private TabBar tabBar;

    private record TabWidget(AbstractWidget widget, int tab) {
    }

    /**
     * @param menu        the menu
     * @param inventory   the player inventory
     * @param title       the title
     * @param imageWidth  the panel width
     * @param imageHeight the panel height
     * @param tabs        the tabs (must match {@link CivMenu#getTabCount()}), empty for no tab row
     */
    protected CivContainerScreen(T menu, Inventory inventory, Component title, int imageWidth, int imageHeight, List<TabBar.Tab> tabs) {
        super(menu, inventory, title, imageWidth, imageHeight);
        this.tabs = List.copyOf(tabs);
    }

    @Override
    protected void init() {
        super.init();
        tabWidgets.clear();
        List<TabBar.Tab> bottom = bottomTabs();
        tabBar = tabs.isEmpty() && bottom.isEmpty() ? null : new TabBar(tabs, bottom, this::isTabShown, leftPos, topPos, imageWidth, imageHeight);
        if (tabBar != null && !tabBar.isShown(menu.getActiveTab())) {
            // The selected tab disappeared (e.g. a job tab after removing the job): the first shown one.
            int first = 0;
            while (first < menu.getTabCount() - 1 && !tabBar.isShown(first)) {
                first++;
            }
            menu.setActiveTab(first);
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, CivMenu.tabButtonId(first));
        }
        initContent();
        updateTabVisibility();
    }

    /**
     * @return the left edge of the panel
     */
    int left() {
        return leftPos;
    }

    /**
     * @return the top edge of the panel
     */
    int top() {
        return topPos;
    }

    /**
     * @return the x position of the player inventory's label (relative to the panel)
     */
    int inventoryLabelX() {
        return inventoryLabelX;
    }

    /**
     * @return the y position of the player inventory's label (relative to the panel)
     */
    int inventoryLabelY() {
        return inventoryLabelY;
    }

    /**
     * @return the text of the player inventory's label
     */
    Component inventoryTitle() {
        return playerInventoryTitle;
    }

    /** Plays the vanilla button click. */
    void clickSound() {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    /** Rebuilds the widgets (a view changed which widgets it shows). */
    void rebuild() {
        rebuildWidgets();
    }

    /**
     * Adds the widgets of the screen; called from {@link #init()} after the layout is known.
     */
    protected abstract void initContent();

    /**
     * Tabs below the panel (e.g. one per job); re-evaluated on every {@link #init()}. Their indices continue after
     * the top tabs.
     *
     * @return the bottom tabs
     */
    protected List<TabBar.Tab> bottomTabs() {
        return List.of();
    }

    /**
     * Whether a tab is shown; a hidden tab keeps its index and cannot be selected. Re-evaluated on every
     * {@link #init()}.
     *
     * @param tab the tab index
     * @return whether the tab is shown
     */
    protected boolean isTabShown(int tab) {
        return true;
    }

    /**
     * Adds a widget that is only visible while the given tab is selected.
     *
     * @param tab    the tab index or {@link CivMenu#ALL_TABS}
     * @param widget the widget
     * @param <W>    the widget type
     * @return the widget
     */
    protected <W extends AbstractWidget> W addTabWidget(int tab, W widget) {
        addRenderableWidget(widget);
        tabWidgets.add(new TabWidget(widget, tab));
        return widget;
    }

    /**
     * Called after the selected tab changed.
     *
     * @param tab the new tab index
     */
    protected void onTabChanged(int tab) {
    }

    /**
     * Selects a tab on client and server.
     *
     * @param tab the tab index
     */
    protected void selectTab(int tab) {
        if (tab == menu.getActiveTab()) {
            return;
        }
        menu.setActiveTab(tab);
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, CivMenu.tabButtonId(tab));
        updateTabVisibility();
        onTabChanged(tab);
    }

    private void updateTabVisibility() {
        for (TabWidget entry : tabWidgets) {
            entry.widget().visible = menu.isTabActive(entry.tab());
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (tabBar != null && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            int tab = tabBar.tabAt(event.x(), event.y());
            if (tab >= 0) {
                selectTab(tab);
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        super.extractBackground(graphics, mouseX, mouseY, a);
        if (tabBar != null) {
            tabBar.extractUnselected(graphics, menu.getActiveTab(), mouseX, mouseY);
        }
        extractBehindPanel(graphics, menu.getActiveTab());
        CivGui.panel(graphics, leftPos, topPos, imageWidth, imageHeight);
        if (tabBar != null) {
            tabBar.extractSelected(graphics, menu.getActiveTab());
        }
        for (Slot slot : menu.slots) {
            if (slot.isActive()) {
                CivGui.slot(graphics, leftPos + slot.x, topPos + slot.y);
            }
        }
        extractTabBackground(graphics, menu.getActiveTab(), mouseX, mouseY);
    }

    /**
     * Draws what sticks out from behind the panel, like the tabs do (absolute coordinates); the panel is drawn over its
     * inner edge.
     *
     * @param graphics the graphics extractor
     * @param tab      the selected tab
     */
    protected void extractBehindPanel(GuiGraphicsExtractor graphics, int tab) {
    }

    /**
     * Draws additional background content of the selected tab (absolute coordinates).
     *
     * @param graphics the graphics extractor
     * @param tab      the selected tab
     * @param mouseX   the mouse x position
     * @param mouseY   the mouse y position
     */
    protected void extractTabBackground(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        extractTitle(graphics, mouseX, mouseY);
        if (showsPlayerInventory()) {
            graphics.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, CivGui.LABEL_COLOR, false);
        }
        extractTabLabels(graphics, menu.getActiveTab(), mouseX, mouseY);
    }

    /**
     * Draws the title line in the top left corner (coordinates relative to the panel); a screen may replace it with a
     * header that stays the same on every tab.
     *
     * @param graphics the graphics extractor
     * @param mouseX   the mouse x position
     * @param mouseY   the mouse y position
     */
    protected void extractTitle(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.text(font, title, titleLabelX, titleLabelY, CivGui.LABEL_COLOR, false);
    }

    /**
     * Draws texts of the selected tab (coordinates relative to the panel).
     *
     * @param graphics the graphics extractor
     * @param tab      the selected tab
     * @param mouseX   the mouse x position
     * @param mouseY   the mouse y position
     */
    protected void extractTabLabels(GuiGraphicsExtractor graphics, int tab, int mouseX, int mouseY) {
    }

    private boolean showsPlayerInventory() {
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory && slot.isActive()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
        if (menu.isReadOnly()) {
            // Every frame: a view may switch a button on again whenever its data changes.
            for (GuiEventListener child : children()) {
                if (child instanceof AbstractWidget widget && greyedWhenReadOnly(widget)) {
                    widget.active = false;
                }
            }
        }
        super.extractRenderState(graphics, mouseX, mouseY, a);
        if (menu.isReadOnly()) {
            extractReadOnlyLook(graphics);
        }
        if (tabBar != null) {
            tabBar.extractTooltip(graphics, font, mouseX, mouseY);
        }
        CivGui.help(graphics, font, leftPos, topPos, imageWidth, mouseX, mouseY, helpLines(menu.getActiveTab()));
    }

    /**
     * Whether a read-only window switches a widget off. A widget that only changes what the viewer sees (a button that shows
     * more lines or another list) keeps working for a stranger: it returns false here.
     *
     * @param widget a widget of the screen
     * @return whether the widget changes the settlement and is greyed out for a stranger; true unless a subclass says otherwise
     */
    protected boolean greyedWhenReadOnly(AbstractWidget widget) {
        return true;
    }

    /** The "Managed by ..." line above the tab row, and the areas of the subclass greyed out. */
    private void extractReadOnlyLook(GuiGraphicsExtractor graphics) {
        for (Rect2i area : readOnlyAreas()) {
            CivGui.greyOut(graphics, area.getX(), area.getY(), area.getWidth(), area.getHeight());
        }
        menu.access().header().ifPresent(header -> graphics.text(font, header, leftPos,
                topPos - (tabBar == null ? 0 : TabBar.TAB_OFFSET) - font.lineHeight - READ_ONLY_GAP, CivGui.HEADER_COLOR, true));
    }

    /**
     * Areas the screen draws and handles itself that a read-only window greys out, such as the ghost slots of a tab (absolute
     * coordinates). Slots of the menu are greyed without it.
     *
     * @return the areas of the selected tab, empty for none
     */
    protected List<Rect2i> readOnlyAreas() {
        return List.of();
    }

    /** A slot a read-only window locks shows greyed; the item stays visible. */
    @Override
    protected void extractSlot(GuiGraphicsExtractor graphics, Slot slot, int mouseX, int mouseY) {
        super.extractSlot(graphics, slot, mouseX, mouseY);
        if (menu.isLocked(slot)) {
            CivGui.slotInactive(graphics, slot.x, slot.y);
        }
    }

    /** A read-only window sends no click on its slots and no shift-click; the server would refuse them. */
    @Override
    protected void slotClicked(Slot slot, int slotId, int buttonNum, ContainerInput containerInput) {
        if (menu.isReadOnly() && (slot != null && menu.isLocked(slot) || containerInput == ContainerInput.QUICK_MOVE)) {
            return;
        }
        super.slotClicked(slot, slotId, buttonNum, containerInput);
    }

    /**
     * The tips and usage info of the selected tab, shown on the help icon ({@link CivGui#help}); hints are never drawn
     * as inline text.
     *
     * @param tab the selected tab
     * @return the help lines, empty for no help icon
     */
    protected List<Component> helpLines(int tab) {
        return List.of();
    }
}
