package com.gilfort.civmod.menu;

import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * The till in the window of a Pantry: members take its emeralds, nobody puts anything in. A class of its own because the client's
 * copy of the container knows no such rule.
 */
final class TillSlot extends CivSlot {

    TillSlot(CivMenu menu, Container container, int index, int x, int y, int... tabs) {
        super(menu, container, index, x, y, tabs);
    }

    @Override
    public boolean mayPlace(ItemStack stack) {
        return false;
    }
}
