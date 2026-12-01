package com.gilfort.civmod.clothing;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

/**
 * The wear a hit does to what a settler wears (vault {@code Systems/Health.md}). The body only shows a copy of each piece, so the
 * wear goes onto the item in the settler's inventory and the copy follows through the inventory's change.
 */
public final class ArmorWear {

    /** The damage of a hit that costs a piece one durability point, as for a player. */
    private static final float DAMAGE_PER_DURABILITY = 4.0F;

    private ArmorWear() {
    }

    /**
     * Wears all four pieces by a hit, by the vanilla rule: a quarter of the damage in durability points, at least 1. A piece that
     * breaks leaves the inventory.
     *
     * @param settler the settler that was hit
     * @param source  the damage
     * @param damage  the damage of the hit
     */
    public static void wear(Settler settler, DamageSource source, float damage) {
        if (damage <= 0.0F) {
            return;
        }
        int durability = Math.max(1, (int) (damage / DAMAGE_PER_DURABILITY));
        boolean worn = false;
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            ItemStack piece = settler.getInventory().getItem(Settler.ARMOR_START + ClothingRules.SLOTS.indexOf(slot));
            Equippable equippable = piece.get(DataComponents.EQUIPPABLE);
            if (equippable != null && equippable.damageOnHurt() && piece.isDamageableItem() && piece.canBeHurtBy(source)) {
                piece.hurtAndBreak(durability, settler, slot);
                worn = true;
            }
        }
        if (worn) {
            // The pieces changed in place: tell the inventory so the shown copies follow now.
            settler.getInventory().setChanged();
        }
    }
}
