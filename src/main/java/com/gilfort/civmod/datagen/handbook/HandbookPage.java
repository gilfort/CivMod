package com.gilfort.civmod.datagen.handbook;

import net.minecraft.resources.Identifier;

/** One page of a Handbook entry. A page id is unique inside its entry. */
sealed interface HandbookPage {

    /**
     * A page of text.
     *
     * @param id    the page id
     * @param title the heading
     * @param text  the Markdown text; a blank line starts a paragraph
     */
    record Text(String id, String title, String text) implements HandbookPage {
    }

    /**
     * A page that shows two crafting recipes, taken from the game's recipe data.
     *
     * @param id     the page id
     * @param first  the upper recipe
     * @param second the lower recipe
     */
    record Recipes(String id, Identifier first, Identifier second) implements HandbookPage {
    }
}
