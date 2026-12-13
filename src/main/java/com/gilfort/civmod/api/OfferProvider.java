package com.gilfort.civmod.api;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Tells what an enchanting table offers a plain book (vault {@code Jobs/Enchanter.md}): the three offers of the table, the
 * topmost last. The Enchanter reads them instead of calculating them itself, so a table that changes the shelves, the costs
 * or the choice of enchantments is followed. The base mod's provider rebuilds the vanilla enchanting menu and answers for every
 * table; an add-on that has a table with a menu of its own registers a {@link TableOfferProvider} instead.
 */
@FunctionalInterface
public interface OfferProvider {

    /**
     * @param level the level
     * @param table the position of the enchanting table
     * @param seed  the seed the table rolls with (the player's enchantment seed at a real table): the same seed gives the same
     *              offers, a new one new costs and enchantments
     * @return the offers of the table to a plain book, one per slot, lowest first (always three)
     */
    List<TableOffer> offers(ServerLevel level, BlockPos table, long seed);
}
