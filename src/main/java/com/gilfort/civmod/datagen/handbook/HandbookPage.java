package com.gilfort.civmod.datagen.handbook;


import java.util.Optional;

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
     * A page that shows one or two crafting recipes, taken from the game's recipe data.
     *
     * @param id     the page id
     * @param first  the upper recipe
     * @param second the lower recipe, empty for a page with one
     */
    record Recipes(String id, Identifier first, Optional<Identifier> second) implements HandbookPage {

        Recipes(String id, Identifier first, Identifier second) {
            this(id, first, Optional.of(second));
        }

        Recipes(String id, Identifier only) {
            this(id, only, Optional.empty());
        }
    }
}
