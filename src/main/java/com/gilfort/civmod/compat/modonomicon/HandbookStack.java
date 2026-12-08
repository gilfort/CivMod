package com.gilfort.civmod.compat.modonomicon;

import com.gilfort.civmod.CivMod;
import com.klikli_dev.modonomicon.registry.DataComponentRegistry;
import com.klikli_dev.modonomicon.registry.ItemRegistry;

import net.minecraft.world.item.ItemStack;

/**
 * The Settler's Handbook as an item: Modonomicon's book item set to {@code civmod:handbook}. This class names Modonomicon
 * types, so only call it after checking that the mod is loaded.
 */
public final class HandbookStack {

    private HandbookStack() {
    }

    /**
     * @return a new handbook
     */
    public static ItemStack create() {
        ItemStack book = new ItemStack(ItemRegistry.MODONOMICON.get());
        book.set(DataComponentRegistry.BOOK_ID.get(), CivMod.id("handbook"));
        return book;
    }
}
