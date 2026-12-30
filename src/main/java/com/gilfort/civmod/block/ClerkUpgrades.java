package com.gilfort.civmod.block;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Using a {@link ClerkUpgrade} item on a Clerk JobBlock (vault {@code Jobs/Clerk.md}). */
final class ClerkUpgrades {

    private ClerkUpgrades() {
    }

    /**
     * Adds the upgrade to the Clerk JobBlock or tells the player that it has it already (action bar); on success the item is used
     * (not with infinite materials).
     *
     * @param level    the dimension
     * @param jobBlock the block entity of the Clerk JobBlock
     * @param player   the player clicking
     * @param stack    the upgrade stack
     * @param upgrade  what the stack adds
     * @return whether the upgrade was added
     */
    static boolean use(ServerLevel level, JobBlockEntity jobBlock, Player player, ItemStack stack, ClerkUpgrade upgrade) {
        BlockPos pos = jobBlock.getBlockPos();
        Component name = new ItemStack(upgrade.item()).getHoverName();
        if (!jobBlock.addUpgrade(upgrade)) {
            player.sendOverlayMessage(Component.translatable("civmod.clerk_upgrade.present", name).withStyle(ChatFormatting.RED));
            return false;
        }
        if (!player.hasInfiniteMaterials()) {
            stack.shrink(1);
        }
        level.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0F, 1.0F);
        player.sendOverlayMessage(Component.translatable("civmod.clerk_upgrade.done", name));
        return true;
    }
}
