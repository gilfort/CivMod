package com.gilfort.civmod.clothing;

import java.util.List;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The outfit of every settler but a Guard: the cloth sets of the Tailor, ranked by their clothing tag ({@link ClothingRules}).
 * Armour without a clothing tag is no clothing.
 */
public final class ClothOutfit implements Outfit {

    /** The one cloth outfit. */
    public static final ClothOutfit INSTANCE = new ClothOutfit();

    private ClothOutfit() {
    }

    @Override
    public int requiredRank(int tier) {
        return ClothingRules.requiredRank(tier);
    }

    @Override
    public int maxRank(int tier) {
        return Integer.MAX_VALUE;
    }

    @Override
    public int rank(ItemStack stack) {
        return ClothingRules.rank(stack);
    }

    @Override
    public boolean meets(ItemStack worn, int tier) {
        return isPart(worn) && rank(worn) >= requiredRank(tier);
    }

    @Override
    public boolean replaces(ItemStack candidate, ItemStack worn, int tier) {
        return ClothingRules.replaces(candidate, worn);
    }

    @Override
    public boolean wearsOut() {
        return true;
    }

    @Override
    public boolean ordersAt(int tier) {
        return true;
    }

    @Override
    public List<Item> itemsFor(int rank, EquipmentSlot slot) {
        return List.of(ClothingRules.clothOf(rank, slot));
    }
}
