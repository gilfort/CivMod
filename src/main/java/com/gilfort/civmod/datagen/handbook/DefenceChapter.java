package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.registry.ModItems;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.world.item.Items;

/**
 * Defence: the Guard family and the rules for health, death and revival (#449). Further entries hang on
 * {@code overview}, directly or through each other.
 */
final class DefenceChapter extends HandbookChapter {

    DefenceChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "defence";
    }

    @Override
    protected String categoryName() {
        return "Defence";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.GUARD_POST.get());
    }

    @Override
    protected void generateEntries() {
        node("overview", "Danger", Items.IRON_SWORD,
                new HandbookPage.Text("guards", "Keeping settlers safe", """
                        Monsters can hurt your settlers, and a settler can die.

                        A Guard Post offers the Guard Job. Guards fight monsters by day and by night.
                        """))
                .withLocation(0, 0);
    }
}
