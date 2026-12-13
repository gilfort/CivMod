package com.gilfort.civmod.logistics;

import com.mojang.serialization.Codec;

import net.minecraft.core.Holder;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * The mark of a request that asks for an enchanted piece (vault {@code Jobs/Enchanter.md}, spec #503): "Diamond pickaxe,
 * enchanted". The request's item stays the plain piece; a stored piece of that item with at least one enchantment that is
 * not a curse fulfils it ({@link #accepts}). The mark also says where the order comes from, which later decides how many
 * enchanted books the Enchanter uses.
 */
public enum EnchantMark implements StringRepresentable {

    /** A plain request: the stored thing must be the requested key itself. */
    NONE("none"),
    /** The player ordered the piece once at the Clerk. */
    FROM_PLAYER("from_player"),
    /** A settler or Guard of need tier 4 asks for it. */
    TIER_4("tier_4"),
    /** A settler or Guard of need tier 5 asks for it. */
    TIER_5("tier_5");

    /** Save codec. */
    public static final Codec<EnchantMark> CODEC = StringRepresentable.fromEnum(EnchantMark::values);

    private final String serializedName;

    EnchantMark(String serializedName) {
        this.serializedName = serializedName;
    }

    @Override
    public String getSerializedName() {
        return serializedName;
    }

    /**
     * @param enchanted whether the box "enchanted" of a one-time order is checked
     * @return the mark of that order; a player never sets a need tier
     */
    public static EnchantMark ofPlayerOrder(boolean enchanted) {
        return enchanted ? FROM_PLAYER : NONE;
    }

    /**
     * @param needTier a need tier, 1 to 5
     * @return the mark of a settler's order at that tier: an enchanted piece is asked for from tier 4 on, and the tier decides
     *         how many books the Enchanter uses; none below
     */
    public static EnchantMark ofNeedTier(int needTier) {
        return needTier >= 5 ? TIER_5 : needTier == 4 ? TIER_4 : NONE;
    }

    /**
     * @return whether the request asks for an enchanted piece
     */
    public boolean isMarked() {
        return this != NONE;
    }

    /**
     * @param asked  the requested thing
     * @param stored a thing in the store
     * @return whether the stored thing fulfils a request for {@code asked} with this mark: the thing itself without a mark;
     *         with a mark the same item and relevant components besides the enchantments, enchanted
     */
    public boolean accepts(ItemKey asked, ItemKey stored) {
        if (!isMarked()) {
            return asked.equals(stored);
        }
        return asked.item().equals(stored.item()) && stored.enchantedPiece() && asked.withoutEnchantments().equals(stored.withoutEnchantments());
    }

    /**
     * @param enchantments the enchantments of a piece
     * @return whether at least one is not a curse; a piece with only curses is not enchanted (the tool staircase counts the same)
     */
    public static boolean hasBlessing(ItemEnchantments enchantments) {
        for (Holder<Enchantment> enchantment : enchantments.keySet()) {
            if (!enchantment.is(EnchantmentTags.CURSE)) {
                return true;
            }
        }
        return false;
    }
}
