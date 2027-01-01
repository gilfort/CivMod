package com.gilfort.civmod.clothing;

import java.util.List;

import com.gilfort.civmod.logistics.EnchantMark;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What a settler's four armour slots hold as its clothing (vault {@code Systems/Needs.md}, "Clothing"; {@code Jobs/Guard.md},
 * "For Guards, armor replaces clothing"): cloth for most settlers ({@link ClothOutfit}), armor for a Guard
 * ({@link com.gilfort.civmod.job.GuardArmor}) and either of the two for a Netherminer and a Mission Job ({@link com.gilfort.civmod.job.ArmorOrCloth}).
 * All rank a piece by a number, ask a minimum rank by need tier and are put on, worn
 * and ordered the same way, so {@link SettlerClothing} and the clothing supply work with whichever outfit a settler has; the
 * outfit only decides what counts, how a piece ranks and what to order.
 */
public interface Outfit {

    /** The rank of a stack that is no part of the outfit. */
    int NO_RANK = ClothingRules.NO_RANK;

    /**
     * @param tier a need tier
     * @return the lowest rank a piece needs to count for that tier; {@link #NO_RANK} when the tier asks for nothing
     */
    int requiredRank(int tier);

    /**
     * @param tier the settler's tier
     * @return the highest rank a settler of that tier puts on; {@link Integer#MAX_VALUE} when the tier sets no ceiling
     */
    int maxRank(int tier);

    /**
     * @param stack a stack
     * @return its rank, {@link #NO_RANK} if it is no part of the outfit
     */
    int rank(ItemStack stack);

    /**
     * @param stack a stack
     * @return whether it is a part of the outfit
     */
    default boolean isPart(ItemStack stack) {
        return rank(stack) != NO_RANK;
    }

    /**
     * @param worn a worn piece
     * @param tier a need tier
     * @return whether the piece counts for that tier's need: a part of the outfit of the required rank or a higher one (and, where
     *         the tier asks for it, enchanted)
     */
    boolean meets(ItemStack worn, int tier);

    /**
     * Whether a settler puts a piece on in place of the one it wears: whether the candidate is allowed at all (a part of the outfit
     * that the settler's tier lets it wear) and then better than the worn piece. The caller checks that both fit the slot.
     *
     * @param candidate the piece that might go on
     * @param worn      what the slot holds now, empty for none
     * @param tier      the settler's tier
     * @return whether the candidate replaces it
     */
    boolean replaces(ItemStack candidate, ItemStack worn, int tier);

    /**
     * @param piece a worn piece
     * @return whether it loses durability by the day
     */
    boolean wearsOut(ItemStack piece);

    /**
     * @param tier a need tier
     * @return the mark of the pieces a settler of that tier orders: {@link EnchantMark#NONE} for plain pieces, the mark of the need
     *         tier where the tier asks for enchanted ones (the Smith makes the plain piece, the Enchanter enchants it)
     */
    EnchantMark enchantMark(int tier);

    /**
     * @param rank a rank above {@link #NO_RANK}
     * @param slot a slot
     * @return the pieces of exactly that rank for the slot that may be ordered, the one to ask for first at the head
     */
    List<Item> itemsFor(int rank, EquipmentSlot slot);
}
