package com.gilfort.civmod.block;

import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Using a board upgrade item on the Mission Board (vault {@code Systems/Mission Jobs.md}). The upgrade cannot be removed;
 * the board offers its missions from the next daily refill on.
 */
final class MissionBoardUpgrades {

    private MissionBoardUpgrades() {
    }

    /**
     * Installs the upgrade or tells the player that the board has it already (action bar); on success the item is used
     * (not with infinite materials).
     *
     * @param level    the dimension
     * @param jobBlock the block entity of the Mission Board
     * @param player   the player clicking
     * @param stack    the upgrade stack
     * @param upgrade  the upgrade the stack installs
     * @return whether the upgrade was installed
     */
    static boolean use(ServerLevel level, JobBlockEntity jobBlock, Player player, ItemStack stack, Identifier upgrade) {
        Component name = stack.getHoverName().copy();
        if (!jobBlock.addBoardUpgrade(upgrade)) {
            player.sendOverlayMessage(Component.translatable("civmod.board_upgrade.present", name).withStyle(ChatFormatting.RED));
            return false;
        }
        if (!player.hasInfiniteMaterials()) {
            stack.shrink(1);
        }
        SettlementWorld.setBoardUpgrades(level, jobBlock.getBlockPos(), jobBlock.getBoardUpgrades());
        level.playSound(null, jobBlock.getBlockPos(), SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0F, 1.0F);
        player.sendOverlayMessage(Component.translatable("civmod.board_upgrade.done", name));
        return true;
    }
}
