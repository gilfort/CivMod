package com.gilfort.civmod.datagen.handbook;

import java.util.List;

import com.klikli_dev.modonomicon.api.datagen.CategoryProviderBase;
import com.klikli_dev.modonomicon.api.datagen.EntryBackground;
import com.klikli_dev.modonomicon.api.datagen.EntryProvider;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;
import com.klikli_dev.modonomicon.api.datagen.book.page.BookCraftingRecipePageModel;
import com.klikli_dev.modonomicon.api.datagen.book.page.BookTextPageModel;
import com.klikli_dev.modonomicon.client.gui.book.theme.GuiSprite;

import net.minecraft.world.level.ItemLike;

/** The one {@link EntryProvider} of the Handbook, filled by {@link HandbookChapter#node}. */
final class HandbookEntry extends EntryProvider {

    /**
     * @param id   the entry id inside its chapter
     * @param name the shown name
     * @param icon the item drawn on the node
     */
    record Node(String id, String name, ItemLike icon) {
    }

    private final Node node;
    private final List<HandbookPage> pages;

    HandbookEntry(CategoryProviderBase chapter, Node node, List<HandbookPage> pages) {
        super(chapter);
        this.node = node;
        this.pages = pages;
    }

    @Override
    protected BookEntryModel additionalSetup(BookEntryModel entry) {
        // No description: Modonomicon would add an empty line to the node's tooltip for an empty one.
        return entry.withDescription("");
    }

    @Override
    protected void generatePages() {
        for (HandbookPage page : pages) {
            switch (page) {
                case HandbookPage.Text text -> textPage(text);
                case HandbookPage.Recipes recipes -> page(recipes.id(), () -> {
                    BookCraftingRecipePageModel model = BookCraftingRecipePageModel.create().withRecipeId1(recipes.first());
                    return recipes.second() == null ? model : model.withRecipeId2(recipes.second());
                });
            }
        }
    }

    private void textPage(HandbookPage.Text text) {
        page(text.id(), () -> BookTextPageModel.create()
                .withTitle(context().pageTitle())
                .withText(context().pageText()));
        pageTitle(text.title());
        pageText(text.text());
    }

    @Override
    protected String entryId() {
        return node.id();
    }

    @Override
    protected String entryName() {
        return node.name();
    }

    @Override
    protected BookIconModel entryIcon() {
        return BookIconModel.create(node.icon());
    }

    @Override
    protected GuiSprite entryBackground() {
        return EntryBackground.SQUARE_GRAY;
    }
}
