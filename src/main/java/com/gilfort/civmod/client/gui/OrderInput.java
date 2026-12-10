package com.gilfort.civmod.client.gui;

import java.util.function.BooleanSupplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.settlement.OneTimeOrders;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * What the player has filled in for a one-time order (vault {@code Jobs/Clerk.md}): the item of the ghost slot and the
 * amount, with the amount field and the "Order" button that belong to them. The "Once" area of the Stock tab
 * ({@link StockOnceArea}) and the order panel of the Storage tab ({@link TerminalOrderPanel}) share it; each places the
 * widgets, draws the slot and sends the order itself.
 */
final class OrderInput {

    static final int AMOUNT_WIDTH = 36;
    private static final int AMOUNT_HEIGHT = 16;
    private static final int AMOUNT_MAX_LENGTH = 4;
    private static final int ORDER_WIDTH = 48;
    private static final int ORDER_HEIGHT = 18;

    /** Whether orders are taken now; the widgets are greyed while they are not. */
    private final BooleanSupplier usable;
    /** The item in the ghost slot, null while it is empty. */
    private @Nullable ItemKey item;
    /** The amount typed into the field, 0 while it is empty or no number. */
    private int amount = 1;
    private @Nullable EditBox amountBox;
    private @Nullable Button orderButton;

    /**
     * @param usable whether orders are taken now
     */
    OrderInput(BooleanSupplier usable) {
        this.usable = usable;
    }

    /** @return the item in the ghost slot, null while it is empty */
    @Nullable ItemKey item() {
        return item;
    }

    /** @return the amount typed into the field, 0 while it is empty or no number */
    int amount() {
        return amount;
    }

    /**
     * @param font the font
     * @param x    the field's left edge (absolute)
     * @param y    the field's top edge (absolute)
     * @return a new amount field showing the amount, for the owner to add to its screen
     */
    EditBox createAmountBox(Font font, int x, int y) {
        EditBox box = new EditBox(font, x, y, AMOUNT_WIDTH, AMOUNT_HEIGHT, Component.translatable("civmod.gui.clerk.stock.once.amount"));
        box.setMaxLength(AMOUNT_MAX_LENGTH);
        box.setValue(amount > 0 ? Integer.toString(amount) : "");
        box.setResponder(text -> {
            amount = StockTabView.parse(text).orElse(0);
            refresh();
        });
        amountBox = box;
        return box;
    }

    /**
     * @param x          the button's left edge (absolute)
     * @param y          the top edge of the amount field next to it; the button is one pixel higher on both sides
     * @param placeOrder what a press does
     * @return a new "Order" button, for the owner to add to its screen
     */
    Button createOrderButton(int x, int y, Runnable placeOrder) {
        Button button = Button.builder(Component.translatable("civmod.gui.clerk.stock.once.order"), pressed -> placeOrder.run())
                .bounds(x, y - 1, ORDER_WIDTH, ORDER_HEIGHT).build();
        orderButton = button;
        return button;
    }

    /** Drops the widgets (the screen removed them); the item and the amount stay. */
    void forgetWidgets() {
        amountBox = null;
        orderButton = null;
    }

    /** Greys the widgets while no orders are taken; "Order" also needs an item and an amount the server takes. */
    void refresh() {
        boolean active = usable.getAsBoolean();
        if (amountBox != null) {
            amountBox.active = active;
            amountBox.setEditable(active);
        }
        if (orderButton != null) {
            orderButton.active = active && isComplete();
        }
    }

    /** @return whether there is an item and an amount the server takes */
    boolean isComplete() {
        return item != null && amount >= 1 && amount <= OneTimeOrders.MAX_AMOUNT;
    }

    /**
     * Puts an item into the ghost slot, as a ghost: the item is not taken.
     *
     * @param stack the item
     * @return whether the slot took it
     */
    boolean setItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        item = ItemKey.of(stack);
        refresh();
        return true;
    }

    /**
     * A click on the ghost slot without an item to put in: a right click empties it.
     *
     * @param event the click
     * @return whether the slot was emptied
     */
    boolean clearOn(MouseButtonEvent event) {
        if (event.button() != InputConstants.MOUSE_BUTTON_RIGHT || item == null) {
            return false;
        }
        item = null;
        refresh();
        return true;
    }

    /** Empties the ghost slot and sets the amount back to 1. */
    void reset() {
        item = null;
        amount = 1;
        if (amountBox != null) {
            amountBox.setValue("1");
        }
        refresh();
    }

    /**
     * @param x the mouse x position
     * @param y the mouse y position
     * @return whether the mouse is over the amount field or the button
     */
    boolean overWidget(double x, double y) {
        return amountBox != null && amountBox.isMouseOver(x, y) || orderButton != null && orderButton.isMouseOver(x, y);
    }

    /** Typing into the amount field must not trigger the inventory key or hotbar swaps. */
    boolean keyPressed(KeyEvent event) {
        return CivGui.typeInto(amountBox, event);
    }
}
