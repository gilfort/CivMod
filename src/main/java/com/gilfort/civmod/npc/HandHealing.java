package com.gilfort.civmod.npc;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * Healing a settler by hand (vault {@code Systems/Health.md}, spec #357): a right click with a Potion of Healing, a Potion of
 * Regeneration or a golden apple gives the settler the vanilla effect of the item. There is no item of our own. It works on a
 * severely injured settler too, which natural healing leaves alone. A visitor of the inn and a settler at full health take
 * nothing, so the item is not wasted and a golden apple stays food for a healthy settler.
 */
final class HandHealing {

    private HandHealing() {
    }

    /**
     * Gives the settler the effect of the item in the hand and uses up one of it as for a player who consumes it: a creative
     * player keeps the item, otherwise the empty bottle of a potion goes back to the player.
     *
     * @param settler the settler that was clicked
     * @param player  the player
     * @param held    the stack in the player's main hand
     * @return whether the item healed the settler; if not, nothing happened to settler or stack
     */
    static boolean tryHeal(Settler settler, ServerPlayer player, ItemStack held) {
        if (settler.isVisitor() || settler.getHealth() >= settler.getMaxHealth() || !heals(held)) {
            return false;
        }
        ItemStack leftover = held.copyWithCount(1).finishUsingItem(player.level(), settler);
        held.consume(1, player);
        if (!leftover.isEmpty() && !player.hasInfiniteMaterials() && !player.getInventory().add(leftover)) {
            player.spawnAtLocation(player.level(), leftover);
        }
        return true;
    }

    /**
     * @param stack an item stack
     * @return whether it is a potion with a healing or regeneration effect, or a golden apple (also the enchanted one)
     */
    static boolean heals(ItemStack stack) {
        if (stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE)) {
            return true;
        }
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (!stack.is(Items.POTION) || contents == null) {
            return false;
        }
        for (MobEffectInstance effect : contents.getAllEffects()) {
            if (effect.getEffect().is(MobEffects.INSTANT_HEALTH) || effect.getEffect().is(MobEffects.REGENERATION)) {
                return true;
            }
        }
        return false;
    }
}
