package com.gilfort.civmod.handbook;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.compat.modonomicon.HandbookStack;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.registry.ModAttachments;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

/**
 * The free Settler's Handbook (vault {@code Systems/Handbook.md}): the first JobBlock a player crafts brings one, once per
 * player and without a message. Without Modonomicon there is no handbook, and the player is not marked as served.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class FreeHandbook {

    private FreeHandbook() {
    }

    @SubscribeEvent
    static void onCrafted(PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && isJobBlock(event.getCrafting()) && isDue(player)) {
            hand(player, HandbookStack.create());
            player.setData(ModAttachments.HANDBOOK_RECEIVED, true);
        }
    }

    /**
     * Puts the book into a free slot or, without one, at the player's feet. {@code Inventory.add} alone would not do: for a
     * creative player with a full inventory it deletes the stack.
     */
    private static void hand(ServerPlayer player, ItemStack book) {
        if (player.getInventory().getFreeSlot() >= 0) {
            player.getInventory().add(book);
        } else {
            player.spawnAtLocation(player.level(), book);
        }
    }

    private static boolean isDue(ServerPlayer player) {
        return CivModConfig.FREE_HANDBOOK.get() && ModList.get().isLoaded(HandbookStack.MODONOMICON_MOD_ID)
                && !player.getData(ModAttachments.HANDBOOK_RECEIVED);
    }

    private static boolean isJobBlock(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof JobBlock;
    }
}
