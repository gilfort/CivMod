package com.gilfort.civmod.datagen.handbook;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.compat.modonomicon.HandbookStack;
import com.klikli_dev.modonomicon.api.datagen.SingleBookSubProvider;
import com.klikli_dev.modonomicon.api.datagen.book.BookModel;

/**
 * The book {@code civmod:handbook} and the order of its chapters.
 * <p>
 * Getting Started is open from the start. Every other chapter opens once its last entry has been read. Inside a chapter
 * an entry opens when its parents have been read. No lock depends on game progress.
 */
final class HandbookBook extends SingleBookSubProvider {

    HandbookBook() {
        super(HandbookStack.BOOK_ID, CivMod.MOD_ID);
    }

    @Override
    protected void generateCategories() {
        GettingStartedChapter gettingStarted = new GettingStartedChapter(this);
        add(gettingStarted.generate());
        for (HandbookChapter chapter : laterChapters()) {
            add(chapter.generate().withCondition(research().entryViewedOnce(gettingStarted.lastEntry())));
        }
    }

    /** The chapters behind Getting Started, in the order of their tabs: Settlers, Jobs, Logistics, Defence. */
    private List<HandbookChapter> laterChapters() {
        return List.of(new SettlersChapter(this), new JobsChapter(this), new LogisticsChapter(this),
                new DefenceChapter(this));
    }

    @Override
    protected BookModel additionalSetup(BookModel book) {
        // Turns the parents of an entry into its lock: it opens once they have been read.
        return book.withGenerateEntryHierarchyResearch(true);
    }

    @Override
    protected void registerDefaultMacros() {
        // Numbers are formatted into the texts (HandbookChapter#text), so no macros are needed.
    }

    @Override
    protected String bookName() {
        return "The Settler's Handbook";
    }

    @Override
    protected String bookTooltip() {
        return "How settlements and settlers work";
    }
}
