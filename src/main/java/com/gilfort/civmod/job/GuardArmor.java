package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.clothing.Outfit;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.logistics.ItemKey;

import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The outfit of a Guard (vault {@code Jobs/Guard.md}, "For Guards, armor replaces clothing", "Armor supply"): armor in the four
 * slots instead of cloth. It follows the tool staircase ({@link ToolStaircase}) like the Guard's weapon: the tier of a piece comes
 * from {@link ToolTiers}, the need tier asks the tier of its band ({@link ToolStaircase#forTier}: T1 from tier 2 on, T2, then T3
 * and T4 enchanted) and a piece above the tier the band allows is not put on.
 * <p>
 * A piece of armor is an item of the vanilla armor tag of its slot ({@code #minecraft:head_armor} and so on) or of a
 * {@code civmod:gear_tier} tag, so a pack sorts modded armor in by tagging it. Cloth is not armor. The rank of a piece is its tier
 * plus 1, so that rank 0 stays "no part", as for cloth. Armor does not wear in step 1: settlers cannot be hurt yet.
 */
public final class GuardArmor implements Outfit {

    /** The one armor outfit. */
    public static final GuardArmor OUTFIT = new GuardArmor();

    private static final Map<EquipmentSlot, TagKey<Item>> ARMOR_TAGS = Map.of(
            EquipmentSlot.HEAD, ItemTags.HEAD_ARMOR,
            EquipmentSlot.CHEST, ItemTags.CHEST_ARMOR,
            EquipmentSlot.LEGS, ItemTags.LEG_ARMOR,
            EquipmentSlot.FEET, ItemTags.FOOT_ARMOR);

    private GuardArmor() {
    }

    @Override
    public int requiredRank(int tier) {
        int required = band(tier).required();
        return required == ToolStaircase.NO_TIER ? NO_RANK : required + 1;
    }

    @Override
    public int maxRank(int tier) {
        return band(tier).allowed() + 1;
    }

    @Override
    public int rank(ItemStack stack) {
        return isArmor(stack) ? ToolTiers.tier(stack) + 1 : NO_RANK;
    }

    @Override
    public boolean meets(ItemStack worn, int tier) {
        return isPart(worn) && rank(worn) >= requiredRank(tier) && (!band(tier).enchanted() || ToolStaircase.isEnchanted(worn));
    }

    @Override
    public boolean replaces(ItemStack candidate, ItemStack worn, int tier) {
        if (!meets(candidate, tier) || !band(tier).allows(candidate)) {
            return false;
        }
        if (!meets(worn, tier) || rank(candidate) > rank(worn)) {
            return true;
        }
        return rank(candidate) == rank(worn) && ClothingRules.isWornOut(worn) && !ClothingRules.isWornOut(candidate);
    }

    /** Armor has no daily wear; it wears only by hits ({@link com.gilfort.civmod.clothing.ArmorWear}). */
    @Override
    public boolean wearsOut(ItemStack piece) {
        return false;
    }

    /** Armor of an enchanted band (need tier 4 and 5) is ordered enchanted, with the mark of the need tier. */
    @Override
    public EnchantMark enchantMark(int tier) {
        return band(tier).enchanted() ? EnchantMark.ofNeedTier(Math.clamp(tier, 1, NeedState.MAX_TIER)) : EnchantMark.NONE;
    }

    @Override
    public List<Item> itemsFor(int rank, EquipmentSlot slot) {
        int tier = rank - 1;
        if (tier < 0 || tier > ToolTiers.MAX_TIER || !ARMOR_TAGS.containsKey(slot)) {
            return List.of();
        }
        return Stream.concat(ToolTiers.itemsOf(ARMOR_TAGS.get(slot)), ToolTiers.itemsTagged(tier)).distinct()
                .filter(item -> isArmorFor(new ItemStack(item), slot) && ToolTiers.tier(new ItemStack(item)) == tier && !ToolTiers.isGolden(new ItemStack(item)))
                .sorted(Comparator.comparing(ItemKey::of, ToolOrders.vanillaFirst()))
                .toList();
    }

    /**
     * @param stack a stack
     * @return whether it is a piece of armor: it fits one of the four slots, is no cloth and is in the vanilla armor tag of its slot
     *         or in a gear tier tag
     */
    public static boolean isArmor(ItemStack stack) {
        return ClothingRules.slotOf(stack).filter(slot -> !ClothingRules.isClothing(stack) && (stack.is(ARMOR_TAGS.get(slot)) || ToolTiers.isTagged(stack))).isPresent();
    }

    private static boolean isArmorFor(ItemStack stack, EquipmentSlot slot) {
        return ClothingRules.slotOf(stack).filter(slot::equals).isPresent() && isArmor(stack);
    }

    /** The band of the staircase that a need tier of the Clothing need asks. */
    private static ToolStaircase.Rule band(int tier) {
        return ToolStaircase.forTier(Math.clamp(tier, 1, NeedState.MAX_TIER));
    }
}
