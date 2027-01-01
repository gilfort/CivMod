package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.clothing.ClothOutfit;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.clothing.Outfit;
import com.gilfort.civmod.logistics.EnchantMark;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The outfit of a settler that goes where it can get hurt without being a Guard (vault {@code Jobs/Netherminer.md},
 * {@code Systems/Mission Jobs.md}): in each slot cloth or armor, both meet the clothing need. Armor ({@link GuardArmor}) replaces cloth, cloth never replaces armor.
 * Which of the two is ordered depends on what the settlement can make ({@link ClothingOrders}).
 * <p>
 * An armor piece ranks above every cloth piece, so that putting it on ends a request for cloth and not the other way round.
 */
public final class ArmorOrCloth implements Outfit {

    /** The one outfit of both. */
    public static final ArmorOrCloth OUTFIT = new ArmorOrCloth();

    /** Added to the rank of armor: above every rank of cloth. */
    private static final int ARMOR_ABOVE_CLOTH = 100;

    private ArmorOrCloth() {
    }

    /**
     * @param settler a settler
     * @return whether it wears armor or cloth: it holds the Netherminer job or a Mission Job
     */
    public static boolean isFor(Settler settler) {
        return settler.getJobs().stream()
                .anyMatch(job -> job.jobType() == ModJobs.NETHERMINER.get() || job.jobType().category() == JobCategory.MISSION);
    }

    @Override
    public int requiredRank(int tier) {
        return ClothOutfit.INSTANCE.requiredRank(tier);
    }

    @Override
    public int maxRank(int tier) {
        return ClothOutfit.INSTANCE.maxRank(tier);
    }

    @Override
    public int rank(ItemStack stack) {
        return GuardArmor.isArmor(stack) ? ARMOR_ABOVE_CLOTH + GuardArmor.OUTFIT.rank(stack) : ClothOutfit.INSTANCE.rank(stack);
    }

    @Override
    public boolean isPart(ItemStack stack) {
        return GuardArmor.isArmor(stack) || ClothingRules.isClothing(stack);
    }

    @Override
    public boolean meets(ItemStack worn, int tier) {
        return GuardArmor.isArmor(worn) ? GuardArmor.OUTFIT.meets(worn, tier) : ClothOutfit.INSTANCE.meets(worn, tier);
    }

    @Override
    public boolean replaces(ItemStack candidate, ItemStack worn, int tier) {
        if (GuardArmor.isArmor(candidate)) {
            return GuardArmor.OUTFIT.replaces(candidate, worn, tier);
        }
        return !GuardArmor.isArmor(worn) && ClothOutfit.INSTANCE.replaces(candidate, worn, tier);
    }

    @Override
    public boolean wearsOut(ItemStack piece) {
        return !GuardArmor.isArmor(piece);
    }

    @Override
    public EnchantMark enchantMark(int tier) {
        return ClothOutfit.INSTANCE.enchantMark(tier);
    }

    @Override
    public List<Item> itemsFor(int rank, EquipmentSlot slot) {
        return ClothOutfit.INSTANCE.itemsFor(rank, slot);
    }
}
