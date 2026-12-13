package com.gilfort.civmod.enchanting;

import java.util.List;

import net.minecraft.world.item.enchantment.EnchantmentInstance;

/**
 * One of the three offers of an enchanting table (vault {@code Jobs/Enchanter.md}): the level it costs and what it would put
 * on the item. The table shows the level and a clue; the enchantments are what a click would apply.
 *
 * @param level        the level the offer costs and enchants at, 0 if the table makes no offer in this slot
 * @param enchantments what the offer puts on the item; empty if it makes none
 */
public record TableOffer(int level, List<EnchantmentInstance> enchantments) {

    /**
     * @param level        the level the offer costs and enchants at
     * @param enchantments what the offer puts on the item
     */
    public TableOffer {
        enchantments = List.copyOf(enchantments);
    }

    /**
     * @return whether a click on this offer would enchant something
     */
    public boolean usable() {
        return level > 0 && !enchantments.isEmpty();
    }
}
