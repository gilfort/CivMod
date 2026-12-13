package com.gilfort.civmod.item;

import com.gilfort.civmod.CivMod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * A right click on an XP item (vault {@code Systems/Settler XP.md}) gives the player its points at once and uses up one item.
 * No orbs appear, so nothing mends the player's gear on the way. It works for every item of the tag
 * {@link XpItems#TAG}, so a pack's own XP item behaves the same as the Experience Nugget.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
final class XpItemUse {

    private XpItemUse() {
    }

    @SubscribeEvent
    static void onRightClick(PlayerInteractEvent.RightClickItem event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ItemStack stack = event.getItemStack();
        int points = XpItems.pointsOf(stack);
        if (points <= 0) {
            return;
        }
        player.giveExperiencePoints(points);
        stack.consume(1, player);
        event.setCancellationResult(InteractionResult.SUCCESS_SERVER);
        event.setCanceled(true);
    }
}
