package com.gilfort.civmod.client.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.gilfort.civmod.config.CivModClientConfig;
import com.gilfort.civmod.config.CivModClientConfig.StorageSort;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * The Storage tab of a Clerk's settler window (vault {@code Jobs/Clerk.md}, terminal): the Clerk's whole storage as a
 * scrolling item grid with search and sort, above the player inventory. Clicks go to the server
 * ({@link StorageTerminal.Click}); outside the Clerk's shift the grid is grey and takes no clicks. The "+" button next
 * to the sort button opens the panel for one-time orders ({@link TerminalOrderPanel}).
 */
final class StorageTabView {

    private static final int COLUMNS = 9;
    private static final int ROWS = 6;
    /** List rows left with the Crafting Upgrade: the grid takes the lower three. */
    private static final int ROWS_ABOVE_GRID = 3;
    private static final int SLOT = 18;
    private static final int GRID_X = CivGui.PADDING;
    private static final int GRID_Y = 18;
    /** Item position of the arrow between the crafting grid and its result. */
    private static final int ARROW_X = GRID_X + 4 * SLOT + 8;
    private static final int SCROLLBAR_X = GRID_X + COLUMNS * SLOT + 2;
    private static final int TOP_ROW_Y = 4;
    private static final int TOP_ROW_HEIGHT = 12;
    /** Gap between the "Inventory" label and the status line. */
    private static final int STATUS_GAP = 6;

    /** The strip outside the left edge of the panel that carries the sort and the order button. */
    private static final int STRIP_WIDTH = 26;
    private static final int STRIP_HEIGHT = 42;
    private static final int STRIP_Y = GRID_Y - 4;
    /** How far the strip reaches under the panel, so the panel's border covers the strip's right border. */
    private static final int STRIP_OVERLAP = 4;
    private static final int BUTTON_SIZE = 16;
    /** Space between the strip's border and its buttons. */
    private static final int STRIP_INSET = 3;
    private static final int ORDER_BUTTON_Y = GRID_Y + BUTTON_SIZE + 2;

    private final SettlerScreen screen;
    private final SettlerMenu menu;
    private final ListScroller scroller;
    private final TerminalOrderPanel orders;
    private EditBox search;
    private Button sort;
    private Button order;
    private int panelWidth;
    private String query = "";
    /** The shown resources, sorted and filtered; rebuilt when the list, the search or the sort changes. */
    private List<Row> shown = List.of();
    private int shownRevision = -1;
    private String shownQuery = "";
    private StorageSort shownSort = StorageSort.AMOUNT;

    /**
     * @param screen the settler screen
     * @param menu   its menu
     */
    StorageTabView(SettlerScreen screen, SettlerMenu menu) {
        this.screen = screen;
        this.menu = menu;
        this.scroller = new ListScroller(screen);
        this.orders = new TerminalOrderPanel(screen, menu, GRID_Y + ROWS * SLOT);
    }

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    /**
     * Adds the search field (the whole top row up to the help icon), the sort and the order button and the widgets of an
     * open order panel (on every rebuild of the screen).
     *
     * @param panelWidth the width of the panel
     */
    void init(int panelWidth) {
        this.panelWidth = panelWidth;
        search = screen.addTabWidget(SettlerMenu.TAB_STORAGE, new EditBox(font(), screen.left() + GRID_X, screen.top() + TOP_ROW_Y,
                panelWidth - CivGui.HELP_ROOM - GRID_X, TOP_ROW_HEIGHT, Component.translatable("civmod.gui.storage.search")));
        search.setValue(query);
        search.setHint(Component.translatable("civmod.gui.storage.search"));
        search.setResponder(text -> query = text);
        int buttonX = screen.left() - STRIP_WIDTH + CivGui.INSET_PADDING + STRIP_INSET;
        sort = screen.addTabWidget(SettlerMenu.TAB_STORAGE, Button.builder(sortLabel(), button -> toggleSort())
                .bounds(buttonX, screen.top() + GRID_Y, BUTTON_SIZE, BUTTON_SIZE).build());
        sort.setTooltip(Tooltip.create(sortTooltip()));
        order = screen.addTabWidget(SettlerMenu.TAB_STORAGE, Button.builder(Component.literal("+"), button -> orders.toggle())
                .bounds(buttonX, screen.top() + ORDER_BUTTON_Y, BUTTON_SIZE, BUTTON_SIZE).build());
        order.setTooltip(Tooltip.create(Component.translatable("civmod.gui.storage.order")));
        orders.init();
        // An open order panel lies over the crafting grid.
        menu.coverCraftingGrid(orders.isOpen());
        updateOrderButton();
    }

    /** The order button opens the panel during the shift only; it can always close an open one. */
    private void updateOrderButton() {
        order.active = orders.isOpen() || menu.terminal().onShift();
    }

    /**
     * @return the area the strip with its buttons takes outside the panel's left edge (absolute), for the recipe
     *         viewers' exclusion zones and the click check
     */
    Rect2i strip() {
        return new Rect2i(screen.left() - STRIP_WIDTH, screen.top() + STRIP_Y, STRIP_WIDTH, STRIP_HEIGHT);
    }

    /**
     * @return the grid of the entries (absolute), which a read-only window greys out
     */
    Rect2i grid() {
        return new Rect2i(screen.left() + GRID_X, screen.top() + GRID_Y, COLUMNS * SLOT, listRows() * SLOT);
    }

    /**
     * @param widget a widget of the screen
     * @return whether it is the search field or the sort button, which only change what the window shows
     */
    boolean onlyLooks(AbstractWidget widget) {
        return widget == search || widget == sort;
    }

    /**
     * Draws the strip behind the panel, so the panel's border covers the strip's right border and the two join (absolute
     * coordinates).
     */
    void extractStrip(GuiGraphicsExtractor graphics) {
        Rect2i strip = strip();
        CivGui.panel(graphics, strip.getX(), strip.getY(), strip.getWidth() + STRIP_OVERLAP, strip.getHeight());
    }

    /**
     * @param mouseX the mouse x position (absolute)
     * @param mouseY the mouse y position (absolute)
     * @return whether the mouse is over the strip
     */
    boolean overStrip(double mouseX, double mouseY) {
        Rect2i strip = strip();
        return strip.contains((int) Math.floor(mouseX), (int) Math.floor(mouseY));
    }

    private static Component sortLabel() {
        return Component.literal(CivModClientConfig.STORAGE_SORT.get().label());
    }

    private static Component sortTooltip() {
        return Component.translatable(CivModClientConfig.STORAGE_SORT.get().tooltipKey());
    }

    private void toggleSort() {
        CivModClientConfig.STORAGE_SORT.set(CivModClientConfig.STORAGE_SORT.get().next());
        CivModClientConfig.SPEC.save();
        sort.setMessage(sortLabel());
        sort.setTooltip(Tooltip.create(sortTooltip()));
    }

    /** One shown resource with its lower-case name, worked out once per list change. */
    private record Row(ItemResource resource, long amount, String name) {
    }

    private static final Comparator<Row> BY_NAME = Comparator.comparing(Row::name);
    private static final Comparator<Row> BY_AMOUNT = Comparator.comparingLong(Row::amount).reversed();

    /** The shown entries, re-sorted only when something changed. */
    private List<Row> shown() {
        StorageTerminal terminal = menu.terminal();
        StorageSort order = CivModClientConfig.STORAGE_SORT.get();
        if (terminal.revision() != shownRevision || !query.equals(shownQuery) || order != shownSort) {
            String needle = query.trim().toLowerCase(Locale.ROOT);
            Comparator<Row> comparator = order == StorageSort.AMOUNT ? BY_AMOUNT.thenComparing(BY_NAME) : BY_NAME.thenComparing(BY_AMOUNT);
            shown = terminal.entries().entrySet().stream()
                    .map(entry -> new Row(entry.getKey(), entry.getValue(), entry.getKey().toStack(1).getHoverName().getString().toLowerCase(Locale.ROOT)))
                    .filter(row -> needle.isEmpty() || row.name().contains(needle))
                    .sorted(comparator)
                    .toList();
            shownRevision = terminal.revision();
            shownQuery = query;
            shownSort = order;
        }
        return shown;
    }

    /** The rows of the list: fewer with the crafting grid below it. */
    private int listRows() {
        return menu.showsCraftingGrid() ? ROWS_ABOVE_GRID : ROWS;
    }

    /** The list rows the open order panel leaves free; scrolling reaches the entries below them. */
    private int visibleRows() {
        return orders.isOpen() && !menu.showsCraftingGrid() ? ROWS - TerminalOrderPanel.HEIGHT / SLOT : listRows();
    }

    private int maxOffset() {
        return Math.max(0, (shown().size() + COLUMNS - 1) / COLUMNS - visibleRows());
    }

    /** The index in {@link #shown()} under the mouse, -1 for none, {@link #shown()}'s size for a free slot. */
    private int indexAt(double mouseX, double mouseY) {
        double relX = mouseX - screen.left() - GRID_X;
        double relY = mouseY - screen.top() - GRID_Y;
        if (relX < 0 || relY < 0 || relX >= COLUMNS * SLOT || relY >= visibleRows() * SLOT) {
            return -1;
        }
        int index = (scroller.offset(maxOffset()) + (int) relY / SLOT) * COLUMNS + (int) relX / SLOT;
        return Math.min(index, shown().size());
    }

    /** Draws the slot backgrounds and the order panel (absolute coordinates). */
    void extractBackground(GuiGraphicsExtractor graphics) {
        for (int i = 0; i < COLUMNS * visibleRows(); i++) {
            CivGui.slot(graphics, screen.left() + GRID_X + (i % COLUMNS) * SLOT, screen.top() + GRID_Y + (i / COLUMNS) * SLOT);
        }
        orders.extractBackground(graphics);
    }

    /** Draws the items, amounts, scrollbar, order panel and status (panel coordinates). */
    void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        StorageTerminal terminal = menu.terminal();
        List<Row> entries = shown();
        int first = scroller.offset(maxOffset()) * COLUMNS;
        int hovered = indexAt(mouseX, mouseY);
        for (int i = 0; i < COLUMNS * visibleRows(); i++) {
            int x = GRID_X + (i % COLUMNS) * SLOT;
            int y = GRID_Y + (i / COLUMNS) * SLOT;
            int index = first + i;
            if (index < entries.size()) {
                ItemStack icon = entries.get(index).resource().toStack(1);
                graphics.item(icon, x, y);
                graphics.itemDecorations(font(), icon, x, y, StorageTerminal.shortAmount(entries.get(index).amount()));
            }
            if (!terminal.onShift()) {
                CivGui.slotInactive(graphics, x, y);
            } else if (index == hovered) {
                CivGui.slotHover(graphics, x, y);
            }
        }
        scroller.extract(graphics, SCROLLBAR_X, GRID_Y, listRows() * SLOT, maxOffset());
        if (menu.showsCraftingGrid() && !orders.isOpen()) {
            extractCraftingGrid(graphics);
        }
        orders.extractLabels(graphics, mouseX, mouseY);
        if (!terminal.onShift()) {
            status(graphics, Component.translatable("civmod.gui.storage.closed"));
        } else if (terminal.entries().isEmpty()) {
            status(graphics, Component.translatable("civmod.gui.storage.empty"));
        }
        if (hovered >= 0 && hovered < entries.size() && menu.getCarried().isEmpty()) {
            graphics.setTooltipForNextFrame(font(), entries.get(hovered).resource().toStack(1), mouseX, mouseY);
        }
    }

    /** The arrow to the result, and the grid greyed outside the Clerk's shift (panel coordinates; the slots are the menu's). */
    private void extractCraftingGrid(GuiGraphicsExtractor graphics) {
        Slot result = menu.getSlot(SettlerMenu.CRAFT_RESULT_SLOT);
        graphics.text(font(), Component.literal("→"), ARROW_X, result.y + 4, CivGui.LABEL_COLOR, false);
        if (!menu.terminal().onShift()) {
            for (int i = SettlerMenu.CRAFT_GRID_START; i <= SettlerMenu.CRAFT_RESULT_SLOT; i++) {
                CivGui.slotInactive(graphics, menu.getSlot(i).x, menu.getSlot(i).y);
            }
        }
    }

    /**
     * Draws a status line below the grid (panel coordinates). It shares the row of the player inventory's label,
     * right-aligned: the grid leaves no room below it.
     */
    private void status(GuiGraphicsExtractor graphics, Component text) {
        int taken = screen.inventoryLabelX() + font().width(screen.inventoryTitle()) + STATUS_GAP;
        int width = panelWidth - CivGui.PADDING - taken;
        Component fitted = CivGui.fit(font(), text, width);
        graphics.text(font(), fitted, panelWidth - CivGui.PADDING - font().width(fitted), screen.inventoryLabelY(), CivGui.HINT_COLOR, false);
    }

    /**
     * A click on the grid: empty-handed left takes a stack, right half a stack, shift-click into the inventory, Ctrl + left
     * click one item (more of the same one with it already on the cursor); with an item on the cursor left stores it,
     * right stores one. The open order panel takes the clicks on the rows it covers.
     *
     * @param event the click
     * @return whether the click was taken
     */
    boolean mouseClicked(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scroller.press(event.x(), event.y(), SCROLLBAR_X, GRID_Y, listRows() * SLOT, maxOffset())) {
            return true;
        }
        if (menu.isReadOnly()) {
            // A stranger only looks: the click on the grid is taken and sends nothing, as the server would refuse it.
            return orders.covers(event.x(), event.y()) || indexAt(event.x(), event.y()) >= 0;
        }
        if (orders.covers(event.x(), event.y())) {
            return orders.mouseClicked(event);
        }
        int index = indexAt(event.x(), event.y());
        if (index < 0) {
            return false;
        }
        if (!menu.terminal().onShift()) {
            return true;
        }
        boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
        if (!right && event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return true;
        }
        ItemStack icon = index < shown().size() ? shown().get(index).resource().toStack(1) : ItemStack.EMPTY;
        StorageTerminal.Action action;
        if (!right && !icon.isEmpty() && event.hasControlDown() && !event.hasShiftDown()) {
            action = StorageTerminal.Action.TAKE_ONE;
        } else if (!menu.getCarried().isEmpty()) {
            action = right ? StorageTerminal.Action.STORE_ONE : StorageTerminal.Action.STORE;
        } else if (icon.isEmpty()) {
            return true;
        } else if (event.hasShiftDown()) {
            action = StorageTerminal.Action.TAKE_TO_INVENTORY;
        } else {
            action = right ? StorageTerminal.Action.TAKE_HALF : StorageTerminal.Action.TAKE_STACK;
        }
        ClientPacketDistributor.sendToServer(new StorageTerminal.Click(menu.containerId, icon, action));
        return true;
    }

    /**
     * @param scrollY the wheel movement
     * @return whether the grid scrolls (the wheel was taken)
     */
    boolean mouseScrolled(double scrollY) {
        return scroller.wheel(scrollY, maxOffset());
    }

    /**
     * @param event the drag
     * @return whether the scrollbar is being dragged
     */
    boolean mouseDragged(MouseButtonEvent event) {
        return scroller.drag(event.y(), GRID_Y, listRows() * SLOT, maxOffset());
    }

    /**
     * @return whether the scrollbar was being dragged
     */
    boolean mouseReleased() {
        return scroller.release();
    }

    /** Typing into the search or the amount field must not trigger the inventory key or hotbar swaps. */
    boolean keyPressed(KeyEvent event) {
        return orders.keyPressed(event) || CivGui.typeInto(search, event);
    }

    /** Closes the order panel (the player left the Storage tab). */
    void closeOrders() {
        orders.close();
    }

    /** @return the ghost targets of the open order panel */
    Map<Integer, Rect2i> ghostTargets() {
        return orders.ghostTargets();
    }

    /** Puts a dragged item into the order panel's ghost slot ({@link TerminalOrderPanel#acceptGhost}). */
    boolean acceptGhost(int target, ItemStack stack) {
        return !menu.isReadOnly() && orders.acceptGhost(target, stack);
    }

    /** The server posted an order: the panel confirms it. */
    void ordered(StorageTerminal.Ordered posted) {
        orders.confirm(posted);
    }

    /** @return the tips of the Storage tab for the help icon */
    List<Component> helpLines() {
        List<Component> lines = new ArrayList<>(List.of(Component.translatable("civmod.gui.storage.help.take"), Component.translatable("civmod.gui.storage.help.take_half"),
                Component.translatable("civmod.gui.storage.help.take_one"), Component.translatable("civmod.gui.storage.help.store"),
                Component.translatable("civmod.gui.storage.help.store_one"), Component.translatable("civmod.gui.storage.help.shift"),
                Component.translatable("civmod.gui.storage.help.order"), Component.translatable("civmod.gui.storage.help.order_slot"),
                Component.translatable("civmod.gui.storage.help.order_slot_clear"),
                Component.translatable("civmod.gui.storage.help.order_enchanted")));
        if (menu.showsCraftingGrid()) {
            lines.add(Component.translatable("civmod.gui.storage.help.craft_stack"));
            lines.add(Component.translatable("civmod.gui.storage.help.craft_fill"));
        }
        return lines;
    }

    /**
     * The list or the shift changed: the first rows are shown again if the list got shorter than the offset, and the
     * order panel and the button that opens it are greyed or not.
     */
    void dataChanged() {
        scroller.offset(maxOffset());
        if (order != null) {
            updateOrderButton();
        }
        orders.update();
    }
}
