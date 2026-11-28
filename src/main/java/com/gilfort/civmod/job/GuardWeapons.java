package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;

/**
 * The weapons of a Guard (vault {@code Jobs/Guard.md}, "Weapons", "Modded weapons through item tags"): swords, axes and
 * spears by their item tags, so modded ones count when a mod tags them. Mace and trident are not in those tags and are not
 * weapons of a Guard. The tool staircase judges them like any tool ({@link ToolStaircase}, tiers from {@link ToolTiers}): a
 * weapon above the tier its skill allows is ignored. Of several on the belt the Guard takes the one with the highest rating
 * (damage times attack speed) among those its skill allows, and one that meets what the skill requires goes first.
 */
final class GuardWeapons {

    /** The tool of the Guard Job for the tool supply: its weapon, shown as an iron sword in the "tool missing" bubble. */
    static final ToolKind KIND = new ToolKind(GuardWeapons::isWeapon, () -> Items.IRON_SWORD, ToolStaircase::forSkill, GuardWeapons::best);

    private GuardWeapons() {
    }

    /**
     * @param stack an item stack
     * @return whether it is a sword, an axe or a spear
     */
    static boolean isWeapon(ItemStack stack) {
        return !stack.isEmpty() && (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES) || stack.is(ItemTags.SPEARS));
    }

    /**
     * @param stacks the stacks of the belt
     * @param rule   what the Guard's skill allows
     * @param isTool which stacks are weapons
     * @return the weapon that meets the requirement of the skill, among those the one with the highest rating (damage times
     *         speed, {@link GuardCombat#weaponRating}); with an equal rating the better ranked one. When none meets it, the
     *         highest rated allowed one.
     */
    static Optional<ItemStack> best(Iterable<ItemStack> stacks, ToolStaircase.Rule rule, Predicate<ItemStack> isTool) {
        Comparator<ItemStack> order = Comparator.<ItemStack>comparingInt(stack -> rule.meets(stack) ? 1 : 0)
                .thenComparingDouble(GuardCombat::weaponRating).thenComparingInt(rule::rank);
        ItemStack best = ItemStack.EMPTY;
        for (ItemStack stack : stacks) {
            if (stack.isEmpty() || !isTool.test(stack) || !rule.allows(stack)) {
                continue;
            }
            if (best.isEmpty() || order.compare(stack, best) > 0) {
                best = stack;
            }
        }
        return best.isEmpty() ? Optional.empty() : Optional.of(best);
    }
}
