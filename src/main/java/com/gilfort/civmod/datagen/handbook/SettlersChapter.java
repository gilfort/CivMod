package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.registry.ModItems;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.world.item.Items;

/**
 * Settlers: needs, entertainment, origins and how new settlers arrive (#447). Further entries hang on {@code overview},
 * directly or through each other.
 */
final class SettlersChapter extends HandbookChapter {

    SettlersChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "settlers";
    }

    @Override
    protected String categoryName() {
        return "Settlers";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.SETTLER_SPAWN_EGG.get());
    }

    @Override
    protected void generateEntries() {
        node("overview", "Your settlers", Items.PLAYER_HEAD,
                new HandbookPage.Text("window", "Meet your settlers", """
                        Right-click a settler with an empty hand to open its window. You see what it is doing, its Jobs,
                        its needs and what it carries.

                        Sneak while you do it to talk to the settler.
                        """))
                .withLocation(0, 0);
    }
}
