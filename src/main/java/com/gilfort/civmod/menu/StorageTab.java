package com.gilfort.civmod.menu;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The "Storage" tab of every JobBlock: its slots (27, a Pantry up to 63 and its till) and the player inventory; shift-click
 * moves items between them only here.
 */
public final class StorageTab extends JobBlockTab {

    private final boolean pantry;

    /**
     * @param pantry whether the JobBlock is a Pantry: its storage can have more than three rows and needs the tall panel, and it
     *               has a till
     */
    public StorageTab(boolean pantry) {
        this.pantry = pantry;
    }

    @Override
    boolean tall() {
        return pantry;
    }

    /**
     * @return whether the tab shows a till besides the storage
     */
    public boolean hasTill() {
        return pantry;
    }

    @Override
    public Component label() {
        return Component.translatable("civmod.gui.job_block.tab.storage");
    }

    @Override
    public ItemStack icon() {
        return new ItemStack(Items.CHEST);
    }

    @Override
    public Group group() {
        return Group.STORAGE;
    }

    @Override
    boolean showsInventory() {
        return true;
    }
}
