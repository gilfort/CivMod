package com.gilfort.civmod.job;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * Efficiency on a collecting tool (vault {@code Systems/Resource Collection Jobs.md}): it speeds up the work at every
 * skill, and among tools of one tier the higher level is taken first ({@link ToolStaircase}). Guard weapons ignore it.
 */
public final class ToolEfficiency {

    /** Work speed added per level, so V doubles it. */
    public static final double SPEED_PER_LEVEL = 0.2;

    private ToolEfficiency() {
    }

    /**
     * @param tool a tool
     * @return its Efficiency level, 0 without
     */
    static int level(ItemStack tool) {
        for (var entry : tool.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).entrySet()) {
            if (entry.getKey().is(Enchantments.EFFICIENCY)) {
                return entry.getIntValue();
            }
        }
        return 0;
    }

    /**
     * @param tool a tool
     * @return what the work speed is multiplied by, on top of the tool's tier
     */
    static double speedFactor(ItemStack tool) {
        return 1.0 + SPEED_PER_LEVEL * level(tool);
    }
}
