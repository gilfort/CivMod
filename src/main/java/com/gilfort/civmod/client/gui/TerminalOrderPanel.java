package com.gilfort.civmod.client.gui;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The order panel of the Storage tab ({@link StorageTabView}, vault {@code Jobs/Clerk.md}): a ghost slot, an amount and
 * the box "enchanted" and "Order" for a one-time order, drawn over the bottom rows of the grid while open. It is greyed outside the Clerk's
 * shift, and shows a confirmation once the server has posted the order.
 */
final class TerminalOrderPanel {

    /** Panel position and size relative to the window. */
    private static final int X = CivGui.PADDING;
    private static final int WIDTH = 162;
    /** The panel's height: two rows of the grid. */
    static final int HEIGHT = 36;
    private static final int ITEM_SIZE = 16;
    /** Left edge of the item in the ghost slot and of the message. */
    private static final int CONTENT_X = X + 5;
    private static final int AMOUNT_X = CONTENT_X + 22;
    private static final int ORDER_X = AMOUNT_X + OrderInput.AMOUNT_WIDTH + 6;
    /** Left edge of the box "enchanted", after the "Order" button (48 wide). */
    private static final int BOX_X = ORDER_X + 48 + 6;
    private static final int ROW_Y = 4;
    private static final int MESSAGE_Y = 24;
    /** The ghost target id of the slot. */
    private static final int SLOT_TARGET = 0;

    private final SettlerScreen screen;
    private final SettlerMenu menu;
    /** Panel y of the order panel's top edge. */
    private final int top;
    private final OrderInput input;
    private boolean open;
    /** The confirmation of the last order, null while there is none. */
    private @Nullable Component message;

    /**
     * @param screen the settler screen
     * @param menu   its menu
     * @param bottom the panel y the order panel ends at
     */
    TerminalOrderPanel(SettlerScreen screen, SettlerMenu menu, int bottom) {
        this.screen = screen;
        this.menu = menu;
        this.top = bottom - HEIGHT;
        this.input = new OrderInput(() -> onShift() && !menu.isReadOnly());
    }

    private static Font font() {
        return Minecraft.getInstance().font;
    }

    /** @return whether the panel is shown */
    boolean isOpen() {
        return open;
    }

    /** Opens or closes the panel; a closed one forgets what was typed. */
    void toggle() {
        if (open) {
            close();
        } else {
            open = true;
            screen.rebuild();
        }
    }

    /** Closes the panel, if it is open. */
    void close() {
        if (open) {
            reset();
            screen.rebuild();
        }
    }

    /** Marks the panel closed and empties it; the caller rebuilds the widgets. */
    private void reset() {
        open = false;
        message = null;
        input.reset();
    }

    /**
     * Adds the amount field and the "Order" button of an open panel (on every rebuild of the screen). A rebuild on
     * another tab closes it: the settler may have lost the Clerk job, which takes the Storage tab away.
     */
    void init() {
        input.forgetWidgets();
        if (menu.getActiveTab() != SettlerMenu.TAB_STORAGE) {
            reset();
        }
        if (!open) {
            return;
        }
        int y = screen.top() + top + ROW_Y;
        screen.addTabWidget(SettlerMenu.TAB_STORAGE, input.createAmountBox(font(), screen.left() + AMOUNT_X, y));
        screen.addTabWidget(SettlerMenu.TAB_STORAGE, input.createOrderButton(screen.left() + ORDER_X, y, this::placeOrder));
        input.refresh();
    }

    private boolean onShift() {
        return menu.terminal().onShift();
    }

    /** Greys the widgets outside the shift; "Order" also needs an item and an amount the server takes. */
    void update() {
        input.refresh();
    }

    /** Sends the order. The input stays until the server confirms it: a refused order gets no answer. */
    private void placeOrder() {
        ItemKey item = input.item();
        if (item == null) {
            return;
        }
        message = null;
        ClientPacketDistributor.sendToServer(new StorageTerminal.Order(menu.containerId, item, input.amount(), input.enchanted()));
    }

    /**
     * Shows the confirmation of a posted order, unless the panel was closed in the meantime, and empties the slot and
     * sets the amount back to 1. Input the player has changed since pressing "Order" stays.
     *
     * @param order the posted order
     */
    void confirm(StorageTerminal.Ordered order) {
        if (open) {
            if (order.item().equals(input.item()) && order.amount() == input.amount() && order.enchanted() == input.enchanted()) {
                input.reset();
            }
            Component name = order.item().toStack().getHoverName();
            message = Component.translatable("civmod.gui.storage.ordered", order.amount(),
                    order.enchanted() ? Component.translatable("civmod.gui.clerk.request.enchanted", name) : name);
        }
    }

    private Rect2i area() {
        return new Rect2i(screen.left() + X, screen.top() + top, WIDTH, HEIGHT);
    }

    private Rect2i boxArea() {
        return new Rect2i(screen.left() + BOX_X, screen.top() + top + ROW_Y + 2, OrderInput.BOX_SIZE, OrderInput.BOX_SIZE);
    }

    private Rect2i slotArea() {
        return new Rect2i(screen.left() + CONTENT_X, screen.top() + top + ROW_Y, ITEM_SIZE, ITEM_SIZE);
    }

    /**
     * @param x the mouse x position
     * @param y the mouse y position
     * @return whether the open panel covers that point
     */
    boolean covers(double x, double y) {
        return open && area().contains((int) Math.floor(x), (int) Math.floor(y));
    }

    /**
     * @return the ghost slot as a drop target for JEI / REI, empty while the panel is closed or greyed
     */
    Map<Integer, Rect2i> ghostTargets() {
        return open && onShift() ? Map.of(SLOT_TARGET, slotArea()) : Map.of();
    }

    /**
     * Puts an item into the ghost slot, as a ghost: the item is not taken.
     *
     * @param target the target id from {@link #ghostTargets()}
     * @param stack  the item
     * @return whether the slot took it
     */
    boolean acceptGhost(int target, ItemStack stack) {
        if (!ghostTargets().containsKey(target) || !input.setItem(stack)) {
            return false;
        }
        message = null;
        screen.clickSound();
        return true;
    }

    /**
     * A click on the open panel. On the ghost slot a click with an item on the cursor puts it in, a right click without
     * one empties it.
     *
     * @param event a click the panel {@link #covers}
     * @return whether the click was taken; false over the amount field and the button, which handle it themselves
     */
    boolean mouseClicked(MouseButtonEvent event) {
        if (input.overWidget(event.x(), event.y())) {
            return false;
        }
        if (boxArea().contains((int) Math.floor(event.x()), (int) Math.floor(event.y()))) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && input.canEnchant()) {
                input.toggleEnchanted();
                screen.clickSound();
            }
            return true;
        }
        if (onShift() && slotArea().contains((int) Math.floor(event.x()), (int) Math.floor(event.y()))) {
            if (!menu.getCarried().isEmpty()) {
                acceptGhost(SLOT_TARGET, menu.getCarried());
            } else if (input.clearOn(event)) {
                screen.clickSound();
            }
        }
        return true;
    }

    /** Typing into the amount field must not trigger the inventory key or hotbar swaps. */
    boolean keyPressed(KeyEvent event) {
        return input.keyPressed(event);
    }

    /** Draws the panel and its ghost slot behind the widgets (absolute coordinates). */
    void extractBackground(GuiGraphicsExtractor graphics) {
        if (open) {
            CivGui.panel(graphics, screen.left() + X, screen.top() + top, WIDTH, HEIGHT);
            CivGui.slot(graphics, screen.left() + CONTENT_X, screen.top() + top + ROW_Y);
        }
    }

    /** Draws the item of the ghost slot and the confirmation (coordinates relative to the window). */
    void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!open) {
            return;
        }
        int slotY = top + ROW_Y;
        ItemKey item = input.item();
        if (item != null) {
            graphics.item(input.shown(item.toStack()), CONTENT_X, slotY);
        }
        input.extractBox(graphics, font(), BOX_X, slotY + 2, boxArea().contains(mouseX, mouseY), mouseX, mouseY);
        if (!onShift()) {
            CivGui.slotInactive(graphics, CONTENT_X, slotY);
        } else if (slotArea().contains(mouseX, mouseY)) {
            CivGui.slotHover(graphics, CONTENT_X, slotY);
            if (item != null && menu.getCarried().isEmpty()) {
                graphics.setTooltipForNextFrame(font(), item.toStack(), mouseX, mouseY);
            }
        }
        if (message != null) {
            graphics.text(font(), CivGui.fit(font(), message, WIDTH - 2 * (CONTENT_X - X)), CONTENT_X, top + MESSAGE_Y,
                    CivGui.LABEL_COLOR, false);
        }
    }
}
