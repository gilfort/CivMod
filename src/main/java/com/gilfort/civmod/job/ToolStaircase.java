package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.settlement.ToolPreference;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * The tool staircase (vault {@code Systems/Needs.md}, decisions of 2026-11-04): the skill a settler has in a Job sets which
 * tool tiers it may use (allowed) and which tier it needs (required). The bands are those of the need tiers
 * ({@link NeedState#tierOf}) and overlap, so a better tool is allowed one band before it is required:
 * <pre>
 * Job skill   required            allowed up to
 * 1-20        nothing             T1
 * 21-40       T1                  T2
 * 41-60       T2                  T3
 * 61-80       T3, enchanted       T4
 * 81-100      T4, enchanted       T4
 * </pre>
 * The table is fixed in code. In the enchanted bands the supply orders an enchanted tool of the required tier ({@link ToolOrders}). A tool above the allowed tier is ignored completely. The staircase applies to every
 * Resource Collection profile whose tool is an axe, hoe, shovel or pickaxe ({@link #appliesTo}), to the weapons of a Guard
 * ({@link GuardWeapons}) and to its armor ({@link GuardArmor}); the answers to "which tool may it use, which does it need"
 * for a skill are a {@link Rule}. Tiers come from {@link ToolTiers}. Among collecting tools of one tier the higher
 * Efficiency goes first ({@link ToolEfficiency}); it means nothing for weapons.
 */
public final class ToolStaircase {

    /** Marks "no tier required". */
    public static final int NO_TIER = -1;

    /** Highest tier allowed in each band (index: need tier - 1). */
    private static final int[] ALLOWED = {1, 2, 3, 4, 4};
    /** Tier required in each band (index: need tier - 1). */
    private static final int[] REQUIRED = {NO_TIER, 1, 2, 3, 4};
    /** First band that also requires an enchanted tool. */
    private static final int FIRST_ENCHANTED_BAND = 4;

    private ToolStaircase() {
    }

    /**
     * What a skill allows and requires of a tool.
     *
     * @param allowed  the highest tool tier it may use
     * @param required the tier it needs, {@link #NO_TIER} if none
     * @param enchanted whether the required tool must be enchanted
     * @param efficiency what Efficiency means for the order of the tools
     */
    public record Rule(int allowed, int required, boolean enchanted, Efficiency efficiency) {

        /** No restriction: every tier is allowed and nothing is required (Jobs outside the staircase). */
        public static final Rule NONE = new Rule(ToolTiers.MAX_TIER, NO_TIER, false);

        /** What Efficiency means for the order of tools of one tier. */
        public enum Efficiency {
            /** The tool of a Resource Collection Job: the higher level goes first. */
            ORDERS_TOOLS,
            /** Weapons and everything else that is no collecting tool. */
            IGNORED
        }

        /** A rule that pays no attention to Efficiency: weapons and everything that is no collecting tool. */
        public Rule(int allowed, int required, boolean enchanted) {
            this(allowed, required, enchanted, Efficiency.IGNORED);
        }

        /** @return this rule for the tool of a Resource Collection Job */
        private Rule collecting() {
            return new Rule(allowed, required, enchanted, Efficiency.ORDERS_TOOLS);
        }

        /**
         * @param stack a tool
         * @return whether the settler may use it: its tier is not above the allowed tier
         */
        public boolean allows(ItemStack stack) {
            return ToolTiers.tier(stack) <= allowed;
        }

        /**
         * @param stack a tool
         * @return whether it is allowed and meets the requirement (tier, and enchanted from skill 61)
         */
        public boolean meets(ItemStack stack) {
            return allows(stack) && ToolTiers.tier(stack) >= required && (!enchanted || isEnchanted(stack));
        }

        /** The rank of a tool that meets the requirement, above the strength of any tool. */
        private static final int MEETS_RANK = 100_000;
        /** The strength of one tier, above that of any Efficiency. */
        private static final int TIER_STRENGTH = 1000;

        /**
         * Orders tools: one that meets the requirement beats one that does not, then the higher tier, then (for a collecting
         * tool) the higher Efficiency, then an enchanted tool.
         *
         * @param stack a tool
         * @return its rank, higher is better
         */
        int rank(ItemStack stack) {
            return (meets(stack) ? MEETS_RANK : 0) + strength(stack);
        }

        /**
         * Orders tools for taking one into use. With {@link ToolPreference#BEST} this is {@link #rank}. With
         * {@link ToolPreference#SMALLEST} a tool that meets the requirement still beats one that does not, but among those
         * that meet it the lower tier wins, then the higher Efficiency, then the plain tool; among those that do not, the
         * higher tier still does.
         *
         * @param stack      a tool
         * @param preference which tool to take
         * @return its value, higher is taken first
         */
        int fetchRank(ItemStack stack, ToolPreference preference) {
            if (preference != ToolPreference.SMALLEST || !meets(stack)) {
                return rank(stack);
            }
            // The lower tier first, then the higher Efficiency, then the plain tool.
            return MEETS_RANK - tierStrength(stack) + efficiencyStrength(stack) - enchantedStrength(stack);
        }

        private int strength(ItemStack stack) {
            return tierStrength(stack) + efficiencyStrength(stack) + enchantedStrength(stack);
        }

        private int tierStrength(ItemStack stack) {
            return ToolTiers.tier(stack) * TIER_STRENGTH;
        }

        /** Two per level, so one level outweighs the enchanted mark. */
        private int efficiencyStrength(ItemStack stack) {
            return efficiency == Efficiency.ORDERS_TOOLS ? 2 * EnchantmentLevels.of(stack, Enchantments.EFFICIENCY) : 0;
        }

        private int enchantedStrength(ItemStack stack) {
            return isEnchanted(stack) ? 1 : 0;
        }
    }

    /**
     * @param skill a Job skill level (1-100)
     * @return the rule for that skill
     */
    public static Rule forSkill(int skill) {
        return forTier(NeedState.tierOf(skill));
    }

    /**
     * @param tier a need tier (1-{@value NeedState#MAX_TIER}), the band of a skill
     * @return the rule of that band: what it allows and what it requires. The armor of a Guard is judged with it
     *         ({@link GuardArmor}).
     */
    public static Rule forTier(int tier) {
        return new Rule(ALLOWED[tier - 1], REQUIRED[tier - 1], tier >= FIRST_ENCHANTED_BAND);
    }

    /**
     * @param profile a Job's profile
     * @param skill   the Job skill level
     * @return the rule of the skill if the staircase applies to the Job, else {@link Rule#NONE}; in both cases with
     *         Efficiency ordering the tools
     */
    public static Rule rule(ResourceCollectionProfile profile, int skill) {
        return (appliesTo(profile) ? forSkill(skill) : Rule.NONE).collecting();
    }

    /**
     * @param profile a Job's profile
     * @return whether the staircase applies: the Job needs a tool and it is an axe, hoe, shovel or pickaxe (addon Jobs
     *         that declare such a tool get it without extra code; fishing rod and shears do not)
     */
    public static boolean appliesTo(ResourceCollectionProfile profile) {
        if (!profile.needsTool()) {
            return false;
        }
        Item icon = profile.toolIcon();
        ItemStack sample = new ItemStack(icon);
        return !sample.isEmpty() && profile.isTool(sample) && (sample.is(ItemTags.AXES) || sample.is(ItemTags.HOES)
                || sample.is(ItemTags.SHOVELS) || sample.is(ItemTags.PICKAXES));
    }

    /**
     * The items a settler may be ordered for a tool kind: of the kind, allowed by the rule and not golden. The one filter
     * of the tool supply's ladder ({@link ToolOrders}) and of the tier the job blocks show.
     *
     * @param kind which items are the Job's tool
     * @param rule what the settler's skill allows
     * @return the orderable items
     */
    static Stream<Item> orderable(Predicate<Item> kind, Rule rule) {
        return BuiltInRegistries.ITEM.stream().filter(kind).map(ItemStack::new)
                .filter(stack -> rule.allows(stack) && !ToolTiers.isGolden(stack)).map(ItemStack::getItem);
    }

    /**
     * @param kind which items are the Job's tool
     * @param rule what the settler's skill allows
     * @param preference the Home Clerk's choice of the best or the smallest tool
     * @return the tier the tool supply asks for first: with "best" the highest tier of an orderable item, with "smallest" the
     *         lowest one that meets the requirement; for an enchanted requirement the tier it names, which is what the supply orders
     *         ({@link ToolOrders}); {@link #NO_TIER} if there is none
     */
    static int askedTier(Predicate<Item> kind, Rule rule, ToolPreference preference) {
        List<Integer> tiers = orderable(kind, rule).map(item -> ToolTiers.tier(new ItemStack(item))).sorted().toList();
        if (tiers.isEmpty()) {
            return NO_TIER;
        }
        if (rule.enchanted() && rule.required() != NO_TIER) {
            return rule.required();
        }
        int highest = tiers.getLast();
        return preference == ToolPreference.SMALLEST ? tiers.stream().filter(tier -> tier >= rule.required()).findFirst().orElse(highest) : highest;
    }

    /**
     * @param stack a tool
     * @return whether it has at least one enchantment that is not a curse
     */
    public static boolean isEnchanted(ItemStack stack) {
        return EnchantMark.hasBlessing(stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY));
    }

    /**
     * The highest need tier whose tool requirement a set of tools meets, judged for a Job skill: the input of the tool
     * need ({@link NeedState}, 1 when nothing is required).
     *
     * @param ruleOf what a skill allows and requires of the Job's tool ({@link ToolKind#ruleOf})
     * @param skill  the Job skill level; it sets which tools are allowed
     * @param tools  the settler's tools of the Job
     * @return the highest band 1-{@value NeedState#MAX_TIER} whose requirement is met
     */
    static int highestMet(IntFunction<Rule> ruleOf, int skill, Iterable<ItemStack> tools) {
        int allowed = ruleOf.apply(skill).allowed();
        int highest = 1;
        for (int band = 2; band <= NeedState.MAX_TIER; band++) {
            Rule ofBand = ruleOf.apply(NeedState.topLevel(band));
            Rule rule = new Rule(allowed, ofBand.required(), ofBand.enchanted());
            boolean met = false;
            for (ItemStack tool : tools) {
                if (rule.meets(tool)) {
                    met = true;
                    break;
                }
            }
            if (met) {
                highest = band;
            }
        }
        return highest;
    }

    /**
     * @param stacks stacks to choose from
     * @param rule   the rule
     * @param kind   what counts as the Job's tool
     * @return the best allowed tool of the kind
     */
    static Optional<ItemStack> best(Iterable<ItemStack> stacks, Rule rule, Predicate<ItemStack> kind) {
        return best(stacks, rule, kind, Comparator.comparingInt(rule::rank));
    }

    /**
     * @param stacks stacks to choose from
     * @param rule   the rule
     * @param kind   what counts as the Job's tool
     * @param better the order of the tools, the better one sorts last
     * @return the best allowed tool of the kind by that order, the first of several that are level
     */
    static Optional<ItemStack> best(Iterable<ItemStack> stacks, Rule rule, Predicate<ItemStack> kind, Comparator<ItemStack> better) {
        ItemStack best = ItemStack.EMPTY;
        for (ItemStack stack : stacks) {
            if (stack.isEmpty() || !kind.test(stack) || !rule.allows(stack)) {
                continue;
            }
            if (best.isEmpty() || better.compare(stack, best) > 0) {
                best = stack;
            }
        }
        return best.isEmpty() ? Optional.empty() : Optional.of(best);
    }
}
