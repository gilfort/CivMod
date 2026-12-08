package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.registry.ModItems;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.world.item.Items;

/**
 * Logistics: warehouses, stock rules, requests, deliveries, the Clerk and the Deliveryman (#448). Further entries hang
 * on {@code overview}, directly or through each other.
 */
final class LogisticsChapter extends HandbookChapter {

    LogisticsChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "logistics";
    }

    @Override
    protected String categoryName() {
        return "Logistics";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.CLERK_BLOCK.get());
    }

    @Override
    protected void generateEntries() {
        node("overview", "Moving goods", Items.CHEST,
                new HandbookPage.Text("clerk_block", "The Clerk Block", """
                        Logistics start at the Clerk Block. It offers two Jobs.

                        The Clerk looks after the settlement's storage. The Deliveryman carries goods from one place to
                        another.
                        """))
                .withLocation(0, 0);
    }
}
