package com.gilfort.civmod.menu;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * A slot bound to one or more tabs of a {@link CivMenu}; it is inactive (hidden and not clickable) while another tab
 * is selected.
 */
public class CivSlot extends Slot {

    private final CivMenu menu;
    private final int[] tabs;

    /**
     * @param menu      the owning menu
     * @param container the backing container
     * @param index     the index within the container
     * @param x         the x position relative to the screen
     * @param y         the y position relative to the screen
     * @param tabs      the tab indices the slot is active on, or {@link CivMenu#ALL_TABS}
     */
    public CivSlot(CivMenu menu, Container container, int index, int x, int y, int... tabs) {
        super(container, index, x, y);
        this.menu = menu;
        this.tabs = tabs.clone();
    }

    /** The container decides what it takes (a Pantry takes food only), as it does for hoppers; a read-only window takes nothing. */
    @Override
    public boolean mayPlace(ItemStack stack) {
        return !menu.isLocked(this) && container.canPlaceItem(getContainerSlot(), stack);
    }

    /** A read-only window gives nothing: no click, double click or number key takes an item out. */
    @Override
    public boolean mayPickup(Player player) {
        return !menu.isLocked(this) && super.mayPickup(player);
    }

    /** A locked slot of a read-only window gets no hover highlight, as it cannot be used. */
    @Override
    public boolean isHighlightable() {
        return !menu.isLocked(this) && super.isHighlightable();
    }

    @Override
    public boolean isActive() {
        for (int tab : tabs) {
            if (menu.isTabActive(tab)) {
                return true;
            }
        }
        return false;
    }
}
