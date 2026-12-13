package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.enchanting.BookPrice;
import com.gilfort.civmod.item.XpItemRules;
import com.gilfort.civmod.job.EnchantPieceNumbers;
import com.gilfort.civmod.job.EnchanterNumbers;
import com.gilfort.civmod.job.SkillRules;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.world.item.Items;

/**
 * The Jobs map entry of the Enchanter (spec #503). Its numbers come from {@link BookPrice}, {@link EnchantPieceNumbers},
 * {@link EnchanterNumbers} and {@link XpItemRules}, so a changed default changes the page.
 */
final class EnchanterEntry {

    /** The level the top offer of a vanilla enchanting table reaches with its 15 bookshelves. */
    private static final int FULL_SHELVES_LEVEL = 30;
    private static final double HUNDREDTHS_PER_PERCENT = 100.0;

    private EnchanterEntry() {
    }

    /**
     * @param jobs         the Jobs map
     * @param craftsperson the node of the Craftsperson, the Enchanter's parent
     */
    static void add(JobsChapter jobs, BookEntryModel craftsperson) {
        jobs.node("enchanter", "Enchanter", Items.ENCHANTING_TABLE, about(), books(), price(), pieces())
                .withLocation(3, 4).withParent(craftsperson);
    }

    private static HandbookPage.Text about() {
        return new HandbookPage.Text("about", "Enchanter", """
                Makes enchanted books from plain books and XP items, and enchants the pieces that are ordered
                enchanted. It crafts no patterns.

                - unlock: bookshelf
                - station: enchanting table, with bookshelves around it
                """);
    }

    private static HandbookPage.Text books() {
        return new HandbookPage.Text("books", "Books", HandbookChapter.text("""
                With nothing ordered, it makes one book at a time from a plain book and XP items in the Home Clerk's
                store. It always takes the top offer of its table, so the bookshelves set the strength: 15 around the
                table give level %d.

                It stops when that store holds %d enchanted books (default). The Books tab of its JobBlock shows the
                count and has a switch for the whole work.

                Two equal books of the same rank become one of the next rank, free of charge, until the highest
                rank is reached.
                """,
                FULL_SHELVES_LEVEL, EnchanterNumbers.currentBookCap()));
    }

    private static HandbookPage.Text price() {
        int points = BookPrice.points(FULL_SHELVES_LEVEL);
        int discountedPoints = BookPrice.discounted(points, SkillRules.MAX_LEVEL);
        return new HandbookPage.Text("price", "What a book costs", HandbookChapter.text("""
                A book costs the XP points of 3 levels, counted down from the level offered. A book of level %d costs
                %d points, which is %d Experience Nuggets of %d points each.

                Each skill level takes %s %% off, with a %d %% chance per book. At skill %d a book of level %d costs
                %d points in %d %% of the cases and the whole price otherwise.
                """,
                FULL_SHELVES_LEVEL, points, Math.ceilDiv(points, XpItemRules.DEFAULT_NUGGET_POINTS),
                XpItemRules.DEFAULT_NUGGET_POINTS,
                HandbookChapter.number(BookPrice.DISCOUNT_PER_LEVEL / HUNDREDTHS_PER_PERCENT), BookPrice.CHANCE_PERCENT,
                SkillRules.MAX_LEVEL, FULL_SHELVES_LEVEL, discountedPoints, BookPrice.CHANCE_PERCENT));
    }

    private static HandbookPage.Text pieces() {
        return new HandbookPage.Text("pieces", "Enchanting pieces", HandbookChapter.text("""
                Only an Enchanter fills an order marked enchanted, from the Home Clerk's store: the plain piece, which
                a producer makes if it is missing, and enchanted books that fit it.

                The books on a piece follow the Enchanter's skill: skill / %d for a settler of need tier 4, skill / %d
                for tier 5 and a number between the two for your own order, at least 1. If fewer books fit, it takes
                all it finds.

                Without a fitting book the order waits and shows "Missing: Enchanted Book".
                """,
                EnchantPieceNumbers.TIER_FOUR_DIVISOR, EnchantPieceNumbers.TIER_FIVE_DIVISOR));
    }
}
