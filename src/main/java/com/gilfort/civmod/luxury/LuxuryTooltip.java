package com.gilfort.civmod.luxury;

import java.util.Optional;

import com.gilfort.civmod.registry.ModDataComponents;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * The tooltip line of an item that runs out in a settler's luxury slot (vault {@code Systems/Needs.md}). It reads the item only,
 * not the {@link LuxuryRules}, which the client does not have.
 */
public final class LuxuryTooltip {

    private LuxuryTooltip() {
    }

    /**
     * @param stack an item
     * @return the days the item has left; empty for an item that never lay in a luxury slot and for one that does not run out
     */
    public static Optional<Component> daysLeftLine(ItemStack stack) {
        return Optional.ofNullable(stack.get(ModDataComponents.LUXURY_LIFE.get()))
                .map(life -> life.daysLeft() == 1 ? Component.translatable("civmod.tooltip.luxury_day_left")
                        : Component.translatable("civmod.tooltip.luxury_days_left", life.daysLeft()));
    }
}
