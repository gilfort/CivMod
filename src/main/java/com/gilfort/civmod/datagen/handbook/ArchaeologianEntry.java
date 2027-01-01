package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.mission.MissionRules;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.world.item.Items;

/** The Jobs map entry of the Archaeologian (spec #592). */
final class ArchaeologianEntry {

    private ArchaeologianEntry() {
    }

    /**
     * @param jobs       the Jobs map
     * @param adventurer the node of the Adventurer, the Archaeologian's parent
     */
    static void add(JobsChapter jobs, BookEntryModel adventurer) {
        jobs.node("archaeologian", "Archaeologian", Items.BRUSH, about(), brush(), digs())
                .withLocation(7, -1).withParent(adventurer);
    }

    private static HandbookPage.Text about() {
        return new HandbookPage.Text("about", "Archaeologian", """
                Goes on digs from the Mission Board and brushes out what is buried there. It follows the rules of
                the Adventurer: chances, armor, weapon, provisions and Totem.

                - unlock: brush
                """);
    }

    private static HandbookPage.Text brush() {
        return new HandbookPage.Text("brush", "The brush", """
                Without a brush it takes no mission. It fetches one from its collect inventory, or the Home Clerk
                orders it.

                The brush loses 1 durability per find. A failed dig costs it nothing. If it breaks, the finds still
                come home.
                """);
    }

    private static HandbookPage.Text digs() {
        return new HandbookPage.Text("digs", "The digs", HandbookChapter.text("""
                From easy to hard: desert well, warm and cold ocean ruins, desert pyramid, trail ruins.

                A success brings 3 to 5 finds, one more per %d skill levels above the dig's level. Smithing templates
                are rare and come from trail ruins only.
                """,
                MissionRules.LEVELS_PER_EXTRA_ROLL));
    }
}
