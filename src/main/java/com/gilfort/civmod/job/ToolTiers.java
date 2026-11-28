package com.gilfort.civmod.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Repairable;
import net.minecraft.world.level.block.Block;

/**
 * The gear tier of a tool, a weapon or a piece of armor (vault {@code Jobs/Guard.md}, "How an item gets its tier"). One rule
 * for everything the staircase judges ({@link ToolStaircase}), checked in this order:
 * <ol>
 * <li>an item tag {@code civmod:gear_tier/0} to {@code civmod:gear_tier/4} on the item (the ship data tags vanilla swords,
 * axes, spears and armor; a modpack sorts modded gear into these tags);</li>
 * <li>for a tool, the {@code #incorrect_for_*_tool} tag of its tool component, so modded tools with a known mining level
 * are classified automatically;</li>
 * <li>the repair material of the {@code repairable} component, looked up in the item tags {@code civmod:material_tier/0}
 * to {@code civmod:material_tier/4} (a pack puts {@code #c:ingots/steel} into {@code material_tier/3} and every steel
 * item counts as T3);</li>
 * <li>otherwise tier 1.</li>
 * </ol>
 * An item in several tags of one step gets the highest of those tiers.
 */
public final class ToolTiers {

    /** Highest tier. */
    public static final int MAX_TIER = 4;

    /** The item tags of the tiers 0 to {@link #MAX_TIER} that sort an item directly, index = tier. */
    private static final List<TagKey<Item>> GEAR_TIER_TAGS = tierTags("gear_tier/");
    /** The item tags of the tiers 0 to {@link #MAX_TIER} that sort a repair material, index = tier. */
    private static final List<TagKey<Item>> MATERIAL_TIER_TAGS = tierTags("material_tier/");

    private static final Map<TagKey<Block>, Integer> TIERS = Map.of(
            BlockTags.INCORRECT_FOR_WOODEN_TOOL, 0,
            BlockTags.INCORRECT_FOR_GOLD_TOOL, 0,
            BlockTags.INCORRECT_FOR_STONE_TOOL, 1,
            BlockTags.INCORRECT_FOR_COPPER_TOOL, 1,
            BlockTags.INCORRECT_FOR_IRON_TOOL, 2,
            BlockTags.INCORRECT_FOR_DIAMOND_TOOL, 3,
            BlockTags.INCORRECT_FOR_NETHERITE_TOOL, 4);

    /** The tier of an item no step sorts. */
    private static final int DEFAULT_TIER = 1;

    private static final double[] MULTIPLIERS = {0.5, 1.0, 1.2, 1.5, 2.0};

    private ToolTiers() {
    }

    private static List<TagKey<Item>> tierTags(String prefix) {
        return IntStream.rangeClosed(0, MAX_TIER).mapToObj(tier -> TagKey.create(Registries.ITEM, CivMod.id(prefix + tier))).toList();
    }

    /**
     * @param stack a tool, a weapon or a piece of armor
     * @return its tier 0 to 4 (1 if no step of the rule knows it)
     */
    public static int tier(ItemStack stack) {
        return tagged(stack).or(() -> miningLevel(stack)).or(() -> material(stack)).orElse(DEFAULT_TIER);
    }

    /**
     * @param stack a stack
     * @return whether a gear tier tag sorts the item itself (step 1 of the rule)
     */
    public static boolean isTagged(ItemStack stack) {
        return tagged(stack).isPresent();
    }

    /**
     * @param tier a tier 0 to {@link #MAX_TIER}
     * @return the items its gear tier tag lists
     */
    static Stream<Item> itemsTagged(int tier) {
        return itemsOf(GEAR_TIER_TAGS.get(tier));
    }

    /**
     * @param tag an item tag
     * @return its items, none if the tag does not exist
     */
    static Stream<Item> itemsOf(TagKey<Item> tag) {
        return BuiltInRegistries.ITEM.get(tag).stream().flatMap(set -> set.stream()).map(Holder::value);
    }

    private static Optional<Integer> tagged(ItemStack stack) {
        for (int tier = MAX_TIER; tier >= 0; tier--) {
            if (stack.is(GEAR_TIER_TAGS.get(tier))) {
                return Optional.of(tier);
            }
        }
        return Optional.empty();
    }

    private static Optional<Integer> miningLevel(ItemStack stack) {
        Tool tool = stack.get(DataComponents.TOOL);
        if (tool == null) {
            return Optional.empty();
        }
        for (Tool.Rule rule : tool.rules()) {
            if (rule.correctForDrops().filter(correct -> !correct).isPresent()) {
                Optional<TagKey<Block>> tag = rule.blocks().unwrapKey();
                if (tag.isPresent() && TIERS.containsKey(tag.get())) {
                    return Optional.of(TIERS.get(tag.get()));
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Integer> material(ItemStack stack) {
        Repairable repairable = stack.get(DataComponents.REPAIRABLE);
        if (repairable == null) {
            return Optional.empty();
        }
        for (int tier = MAX_TIER; tier >= 0; tier--) {
            TagKey<Item> tag = MATERIAL_TIER_TAGS.get(tier);
            if (repairable.items().stream().anyMatch(material -> material.is(tag))) {
                return Optional.of(tier);
            }
        }
        return Optional.empty();
    }

    /**
     * @param stack a tool, a weapon or a piece of armor
     * @return whether it is golden (tier 0 like wood): by the mining level of a golden tool, or because it is repaired with
     *         gold. The tool supply never orders golden gear, it uses some only when it already lies in the Clerk store.
     */
    public static boolean isGolden(ItemStack stack) {
        Tool tool = stack.get(DataComponents.TOOL);
        boolean goldenTool = tool != null && tool.rules().stream().anyMatch(rule -> rule.correctForDrops().filter(correct -> !correct).isPresent()
                && rule.blocks().unwrapKey().filter(BlockTags.INCORRECT_FOR_GOLD_TOOL::equals).isPresent());
        Repairable repairable = stack.get(DataComponents.REPAIRABLE);
        boolean repairedWithGold = repairable != null
                && repairable.items().stream().anyMatch(material -> material.is(ItemTags.GOLD_TOOL_MATERIALS) || material.is(ItemTags.REPAIRS_GOLD_ARMOR));
        return goldenTool || repairedWithGold;
    }

    /**
     * @param tier a tool tier
     * @return the speed multiplier of that tier (T0 ×0.5, T1 ×1, T2 ×1.2, T3 ×1.5, T4 ×2)
     */
    public static double multiplier(int tier) {
        return MULTIPLIERS[Math.max(0, Math.min(MAX_TIER, tier))];
    }
}
