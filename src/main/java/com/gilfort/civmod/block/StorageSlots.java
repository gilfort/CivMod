package com.gilfort.civmod.block;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * The storage slots of a JobBlock without its till: what CivMod's stock, Delivery Slips and Deliverymen see of a Pantry, so the
 * emeralds in the till are never stock.
 *
 * @param jobBlock the JobBlock
 */
record StorageSlots(JobBlockEntity jobBlock) implements Container {

    @Override
    public int getContainerSize() {
        return jobBlock.storageSize();
    }

    @Override
    public boolean isEmpty() {
        for (int slot = 0; slot < getContainerSize(); slot++) {
            if (!getItem(slot).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        return jobBlock.getItem(slot);
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        return jobBlock.removeItem(slot, count);
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        return jobBlock.removeItemNoUpdate(slot);
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        jobBlock.setItem(slot, stack);
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return jobBlock.canPlaceItem(slot, stack);
    }

    @Override
    public void setChanged() {
        jobBlock.setChanged();
    }

    @Override
    public boolean stillValid(Player player) {
        return jobBlock.stillValid(player);
    }

    @Override
    public void clearContent() {
        for (int slot = 0; slot < getContainerSize(); slot++) {
            jobBlock.setItem(slot, ItemStack.EMPTY);
        }
    }
}
