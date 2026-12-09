package com.gilfort.civmod.datagen.handbook;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.compat.modonomicon.HandbookStack;
import com.klikli_dev.modonomicon.api.datagen.SingleBookSubProvider;
import com.klikli_dev.modonomicon.api.datagen.book.BookCategoryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryParentModel;

import net.minecraft.resources.Identifier;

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
        add(lockEntries(gettingStarted.generate()));
        for (HandbookChapter chapter : laterChapters()) {
            add(lockEntries(chapter.generate()).withCondition(research().entryViewedOnce(gettingStarted.lastEntry())));
        }
    }

    /**
     * Locks every entry of a chapter behind its parent: it opens once the parent has been read, and its tooltip names
     * the parent. Modonomicon's own switch for this ({@code withGenerateEntryHierarchyResearch}) puts the locked entry's
     * name into the tooltip instead.
     */
    private BookCategoryModel lockEntries(BookCategoryModel chapter) {
        Map<Identifier, BookEntryModel> entries = new HashMap<>();
        chapter.getEntries().forEach(entry -> entries.put(entry.getId(), entry));
        for (BookEntryModel entry : chapter.getEntries()) {
            List<BookEntryParentModel> parents = entry.getParents();
            if (parents.size() > 1) {
                throw new IllegalStateException("Entry " + entry.getId() + " has several parents: " + parents);
            }
            for (BookEntryParentModel parent : parents) {
                BookEntryModel parentEntry = entries.get(parent.getEntryId());
                if (parentEntry == null) {
                    throw new IllegalStateException("Entry " + entry.getId() + " has the parent " + parent.getEntryId()
                            + ", which is not in its chapter");
                }
                entry.withCondition(research().entryViewedOnce(parentEntry));
            }
        }
        return chapter;
    }

    /** The chapters behind Getting Started, in the order of their tabs: Settlers, Jobs, Logistics, Defence. */
    private List<HandbookChapter> laterChapters() {
        return List.of(new SettlersChapter(this), new JobsChapter(this), new LogisticsChapter(this),
                new DefenceChapter(this));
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
