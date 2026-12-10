package com.gilfort.civmod.client.gui;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StorageTerminal;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The order panel of the Storage tab ({@link StorageTabView}, vault {@code Jobs/Clerk.md}): a ghost slot, an amount and
 * "Order" for a one-time order, drawn over the bottom rows of the grid while open. It is greyed outside the Clerk's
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
    private static final int AMOUNT_WIDTH = 36;
    private static final int ORDER_X = AMOUNT_X + AMOUNT_WIDTH + 6;
    private static final int ORDER_WIDTH = 48;
    private static final int ROW_Y = 4;
    private static final int MESSAGE_Y = 24;
    private static final int AMOUNT_MAX_LENGTH = 4;
    /** The ghost target id of the slot. */
    private static final int SLOT_TARGET = 0;

    private final SettlerScreen screen;
    private final SettlerMenu menu;
    /** Panel y of the order panel's top edge. */
    private final int top;
    private boolean open;
    /** The item in the ghost slot, null while it is empty. */
    private @Nullable ItemKey item;
    /** The amount typed into the field, 0 while it is empty or no number. */
    private int amount = 1;
    /** The confirmation of the last order, null while there is none. */
    private @Nullable Component message;
    private @Nullable EditBox amountBox;
    private @Nullable Button orderButton;

    /**
     * @param screen the settler screen
     * @param menu   its menu
     * @param bottom the panel y the order panel ends at
     */
    TerminalOrderPanel(SettlerScreen screen, SettlerMenu menu, int bottom) {
        this.screen = screen;
        this.menu = menu;
        this.top = bottom - HEIGHT;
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
        item = null;
        amount = 1;
        message = null;
    }

    /**
     * Adds the amount field and the "Order" button of an open panel (on every rebuild of the screen). A rebuild on
     * another tab closes it: the settler may have lost the Clerk job, which takes the Storage tab away.
     */
    void init() {
        amountBox = null;
        orderButton = null;
        if (menu.getActiveTab() != SettlerMenu.TAB_STORAGE) {
            reset();
        }
        if (!open) {
            return;
        }
        int y = screen.top() + top + ROW_Y;
        EditBox box = screen.addTabWidget(SettlerMenu.TAB_STORAGE, new EditBox(font(), screen.left() + AMOUNT_X, y, AMOUNT_WIDTH,
                ITEM_SIZE, Component.translatable("civmod.gui.clerk.stock.once.amount")));
        box.setMaxLength(AMOUNT_MAX_LENGTH);
        box.setValue(amount > 0 ? Integer.toString(amount) : "");
        box.setResponder(text -> {
            amount = StockTabView.parse(text).orElse(0);
            update();
        });
        amountBox = box;
        orderButton = screen.addTabWidget(SettlerMenu.TAB_STORAGE,
                Button.builder(Component.translatable("civmod.gui.clerk.stock.once.order"), button -> placeOrder())
                        .bounds(screen.left() + ORDER_X, y - 1, ORDER_WIDTH, ITEM_SIZE + 2).build());
        update();
    }

    private boolean onShift() {
        return menu.terminal().onShift();
    }

    /** Greys the widgets outside the shift; "Order" also needs an item and an amount the server takes. */
    void update() {
        if (amountBox != null) {
            amountBox.active = onShift();
            amountBox.setEditable(onShift());
        }
        if (orderButton != null) {
            orderButton.active = onShift() && item != null && amount >= 1 && amount <= OneTimeOrders.MAX_AMOUNT;
        }
    }

    /** Sends the order, then empties the slot and sets the amount back to 1. */
    private void placeOrder() {
        if (item == null || amountBox == null) {
            return;
        }
        ClientPacketDistributor.sendToServer(new StorageTerminal.Order(menu.containerId, item, amount));
        item = null;
        message = null;
        // The responder takes the amount over and greys "Order" out.
        amountBox.setValue("1");
        update();
    }

    /**
     * Shows the confirmation of a posted order, unless the panel was closed in the meantime.
     *
     * @param order the posted order
     */
    void confirm(StorageTerminal.Ordered order) {
        if (open) {
            message = Component.translatable("civmod.gui.storage.ordered", order.amount(), order.item().toStack().getHoverName());
        }
    }

    private Rect2i area() {
        return new Rect2i(screen.left() + X, screen.top() + top, WIDTH, HEIGHT);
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
        if (!ghostTargets().containsKey(target) || stack.isEmpty()) {
            return false;
        }
        item = ItemKey.of(stack);
        message = null;
        update();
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
        if (amountBox != null && amountBox.isMouseOver(event.x(), event.y())
                || orderButton != null && orderButton.isMouseOver(event.x(), event.y())) {
            return false;
        }
        if (onShift() && slotArea().contains((int) Math.floor(event.x()), (int) Math.floor(event.y()))) {
            if (!menu.getCarried().isEmpty()) {
                acceptGhost(SLOT_TARGET, menu.getCarried());
            } else if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && item != null) {
                item = null;
                update();
                screen.clickSound();
            }
        }
        return true;
    }

    /** Typing into the amount field must not trigger the inventory key or hotbar swaps. */
    boolean keyPressed(KeyEvent event) {
        if (amountBox != null && amountBox.isFocused() && amountBox.visible && !event.isEscape()) {
            amountBox.keyPressed(event);
            return true;
        }
        return false;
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
        if (item != null) {
            graphics.item(item.toStack(), CONTENT_X, slotY);
        }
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
