package com.gilfort.civmod.client.gui;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.StockTab;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The "Once" area of the Clerk's Stock tab ({@link StockTabView}, grid view): a label, a ghost slot for the item, the amount
 * field, the box "enchanted" and the "Order" button of a one-time order (vault {@code Jobs/Clerk.md}). Its
 * {@link OrderInput} keeps what the player has filled in so far.
 */
final class StockOnceArea {

    private static final int SLOT_X = 40;
    private static final int ITEM_SIZE = 16;
    private static final int AMOUNT_X = 62;
    private static final int ORDER_X = 102;
    private static final int BOX_X = 154;
    /** Distance of the box from the top of the area, so it sits level with the slot's centre. */
    private static final int BOX_OFFSET_Y = 2;
    /** Distance of the label's text from the top of the area, so it sits level with the slot's centre. */
    private static final int LABEL_OFFSET_Y = 4;

    private final JobBlockScreen screen;
    private final JobBlockMenu menu;
    private final StockTab stock;
    /** Panel y of the area. */
    private final int top;
    private final OrderInput input;

    /**
     * @param screen the screen showing the tab
     * @param stock  the tab
     * @param top    the panel y of the area
     */
    StockOnceArea(JobBlockScreen screen, StockTab stock, int top) {
        this.screen = screen;
        this.menu = screen.getMenu();
        this.stock = stock;
        this.top = top;
        this.input = new OrderInput(() -> !menu.isReadOnly());
    }

    private Font font() {
        return screen.getFont();
    }

    /** Drops the widgets (the screen removed them); the item and the amount stay. */
    void forgetWidgets() {
        input.forgetWidgets();
    }

    /** Adds the amount field and the "Order" button (called on every widget rebuild of the grid view). */
    void init() {
        int y = screen.top() + top;
        screen.addWidget(stock.index(), input.createAmountBox(font(), screen.left() + AMOUNT_X, y));
        screen.addWidget(stock.index(), input.createOrderButton(screen.left() + ORDER_X, y, this::placeOrder));
        input.refresh();
    }

    /** Sends the order, then empties the slot and sets the amount back to 1. */
    private void placeOrder() {
        ItemKey item = input.item();
        if (item == null || !input.isComplete()) {
            return;
        }
        ClientPacketDistributor.sendToServer(new ClerkTabData.Order(menu.containerId, item, input.amount(), input.enchanted()));
        screen.clickSound();
        input.reset();
        screen.rebuild();
    }

    /**
     * Puts an item into the ghost slot, as a ghost: the item is not taken.
     *
     * @param stack the item
     * @return whether the slot took it
     */
    boolean setItem(ItemStack stack) {
        if (!input.setItem(stack)) {
            return false;
        }
        screen.clickSound();
        return true;
    }

    /** @return whether the ghost slot holds no item */
    boolean isEmpty() {
        return input.item() == null;
    }

    /** The ghost slot's area, absolute. */
    Rect2i slotArea() {
        return new Rect2i(screen.left() + SLOT_X, screen.top() + top, ITEM_SIZE, ITEM_SIZE);
    }

    /** The box "enchanted", absolute. */
    private Rect2i boxArea() {
        return new Rect2i(screen.left() + BOX_X, screen.top() + top + BOX_OFFSET_Y, OrderInput.BOX_SIZE, OrderInput.BOX_SIZE);
    }

    /**
     * @param event a click
     * @return whether it hit the box "enchanted" (a left click checks or unchecks it)
     */
    boolean mouseClickedBox(MouseButtonEvent event) {
        if (!boxArea().contains((int) Math.floor(event.x()), (int) Math.floor(event.y()))) {
            return false;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && input.canEnchant()) {
            input.toggleEnchanted();
            screen.clickSound();
        }
        return true;
    }

    /** A right click on the slot empties it; every click on it is taken. */
    boolean mouseClicked(MouseButtonEvent event) {
        if (input.clearOn(event)) {
            screen.clickSound();
        }
        return true;
    }

    /** Typing into the amount field must not trigger the inventory key or hotbar swaps. */
    boolean keyPressed(KeyEvent event) {
        return input.keyPressed(event);
    }

    /** Draws the label and the ghost slot; a hovered, filled slot shows the item's name as tooltip (coordinates relative to the panel). */
    void extract(GuiGraphicsExtractor graphics, boolean hovered, int mouseX, int mouseY) {
        graphics.text(font(), Component.translatable("civmod.gui.clerk.stock.once"), CivGui.PADDING, top + LABEL_OFFSET_Y, CivGui.LABEL_COLOR, false);
        CivGui.slot(graphics, SLOT_X, top);
        ItemKey item = input.item();
        if (item != null) {
            graphics.item(input.shown(item.toStack()), SLOT_X, top);
        }
        input.extractBox(graphics, font(), BOX_X, top + BOX_OFFSET_Y, boxArea().contains(mouseX, mouseY), mouseX, mouseY);
        if (hovered) {
            CivGui.slotHover(graphics, SLOT_X, top);
            if (item != null) {
                graphics.setComponentTooltipForNextFrame(font(), List.of(item.toStack().getHoverName()), mouseX, mouseY);
            }
        }
    }
}
