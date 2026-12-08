package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.registry.ModItems;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;

/**
 * The Jobs map. The core node {@code basics} sits at (0, 0). The Base Jobs hang on it and their Specializations on
 * them, each group in a class and a part of the map of its own:
 * <ul>
 * <li>{@link CollectingAndServiceJobEntries} above the core node,</li>
 * <li>{@link ProducingJobEntries} below it.</li>
 * </ul>
 * The rows -1 to 1 belong to this class.
 */
final class JobsChapter extends HandbookChapter {

    JobsChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "jobs";
    }

    @Override
    protected String categoryName() {
        return "Jobs";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.LUMBERJACK_BLOCK.get());
    }

    @Override
    protected void generateEntries() {
        BookEntryModel core = node("basics", "How Jobs work", Items.IRON_PICKAXE, JobBasics.pages()).withLocation(0, 0);
        jumpNode("logistics", "Logistics", ModItems.CLERK_BLOCK.get()).withLocation(-2, 0).withParent(core);
        jumpNode("defence", "Defence", ModItems.GUARD_POST.get()).withLocation(2, 0).withParent(core);
        CollectingAndServiceJobEntries.add(this, core);
        ProducingJobEntries.add(this, core);
    }

    /** A node without pages that opens another chapter. */
    private BookEntryModel jumpNode(String chapter, String name, ItemLike icon) {
        return node("to_" + chapter, name, icon).withCategoryToOpen(CivMod.id(chapter));
    }
}
