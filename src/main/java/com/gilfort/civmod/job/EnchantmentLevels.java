package com.gilfort.civmod.job;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** The enchantment levels written on a stack, read by key, so that no registry lookup is needed. */
final class EnchantmentLevels {

    private EnchantmentLevels() {
    }

    /**
     * @param stack       a stack
     * @param enchantment an enchantment
     * @return its level on the stack, 0 without
     */
    static int of(ItemStack stack, ResourceKey<Enchantment> enchantment) {
        for (var entry : stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet()) {
            if (entry.getKey().is(enchantment)) {
                return entry.getIntValue();
            }
        }
        return 0;
    }
}
