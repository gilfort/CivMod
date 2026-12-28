package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.luxury.HomePart;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.npc.Settler;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.world.item.Items;

/**
 * The Settlers map entry of luxury goods (spec #522). Its numbers come from {@link LuxuryRules} and {@link Settler}, so a
 * changed default changes the page.
 */
final class LuxuryEntry {

    private LuxuryEntry() {
    }

    /**
     * @param settlers the Settlers map
     * @param needs    the node of the needs, the entry's parent
     */
    static void add(SettlersChapter settlers, BookEntryModel needs) {
        LuxuryRules rules = HandbookChapter.luxuryRules();
        settlers.node("luxury", "Luxury goods", Items.PAINTING,
                new HandbookPage.Text("score", "Luxury goods", HandbookChapter.text("""
                        From tier 3 on every settler, Guards too, wants a luxury score out of %d (default):

                        - tier 3: %d
                        - tier 4: %d
                        - tier 5: %d

                        A home gives at most %d and possessions at most %d.
                        """,
                        Luxury.MAX, rules.threshold(3), rules.threshold(4), rules.threshold(5), rules.homeCap(), rules.possessionsCap())),
                new HandbookPage.Text("home", "A home", HandbookChapter.text("""
                        Around the own bed (default), each counts once:

                        - carpet: %d
                        - light: %d
                        - painting or filled item frame: %d
                        - flower: %d
                        - other beds (at most %d): %d
                        """,
                        rules.points(HomePart.CARPET), rules.points(HomePart.LIGHT), rules.points(HomePart.PICTURE),
                        rules.points(HomePart.FLOWER), rules.maxOtherBeds(), rules.points(HomePart.BED_SPACING))),
                new HandbookPage.Text("where", "Where to put it", HandbookChapter.text("""
                        A square of %d by %d blocks around the foot of the bed counts, from %d below it to %d above.

                        The settler looks when it wakes up. Without an own bed it has no home. A candle counts while lit.
                        """,
                        2 * rules.frame().radius() + 1, 2 * rules.frame().radius() + 1, rules.frame().below(), rules.frame().above())),
                possessionsPage(rules),
                new HandbookPage.Text("supply", "Fetching", """
                        A settler short of its score gets items through its Home Clerk, like a tool: an ornament first,
                        then a book, then food (default), one per group, only as many as it needs.

                        What the store lacks is ordered. Without a Home Clerk, or with Auto supply off, nothing is fetched.
                        """),
                new HandbookPage.Text("lasting", "Running out", HandbookChapter.text("""
                        In a luxury slot good food lasts %d days and a book %d days (default), then it is gone. An ornament
                        stays.

                        The item's tooltip shows the days left. They only count in a luxury slot.
                        """,
                        rules.possessions().get("good_food").days(), rules.possessions().get("book").days())))
                .withLocation(2, 2).withParent(needs);
    }

    private static HandbookPage.Text possessionsPage(LuxuryRules rules) {
        return new HandbookPage.Text("possessions", "Possessions", HandbookChapter.text("""
                A settler has %d luxury slots on its Inventory tab. Each group counts once (default):

                - cake, golden carrot or pumpkin pie: %d
                - book or written book: %d
                - gold ingot or amethyst shard: %d
                """,
                Settler.LUXURY_SIZE, rules.possessions().get("good_food").points(), rules.possessions().get("book").points(),
                rules.possessions().get("ornament").points()));
    }
}
