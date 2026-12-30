package com.gilfort.civmod.menu;

import java.util.Optional;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.ClerkUpgrades;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.ownership.JobBlockAccess;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;

/**
 * The Patterns window of a producing JobBlock, opened from a Clerk's recipe tab: a {@link JobBlockMenu} with the Patterns
 * tabs only, so nothing else of the block is reachable from afar. Instead of the distance to the block it stays open while
 * the player is at the Clerk (the settler or its block), the Clerk is on shift with the Recipe Upgrade, and the block is
 * still a loaded producing JobBlock of the settlement. Ownership is that of the block's own window.
 */
final class RemotePatterns {

    private RemotePatterns() {
    }

    /**
     * Opens the window in place of the Clerk's, if the block may be edited from this Clerk now.
     *
     * @param player  the player at the Clerk
     * @param settler the Clerk
     * @param pos     the chosen block
     */
    static void open(ServerPlayer player, Settler settler, BlockPos pos) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return;
        }
        Optional<BlockPos> clerk = StorageTerminal.clerkOf(settler.getJobs()).filter(found -> usable(player, settler, found, pos));
        if (clerk.isEmpty() || !(level.getBlockEntity(pos) instanceof JobBlockEntity block)
                || !(block.getBlockState().getBlock() instanceof JobBlock jobBlock)) {
            return;
        }
        JobBlockInfo info = JobBlockInfo.of(jobBlock.getJobType(), block.getJobLevel(), JobBlockAccess.of(level, pos, player)).asPatternsOnly();
        BlockPos at = clerk.get();
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new JobBlockMenu(id, inventory, block, info,
                viewer -> !block.isRemoved() && usable(viewer, settler, at, block.getBlockPos())), block.getDisplayName()),
                buffer -> JobBlockInfo.STREAM_CODEC.encode(buffer, info));
    }

    /** Whether this player at this Clerk may have the Patterns of the block open now. */
    private static boolean usable(Player player, Settler settler, BlockPos clerk, BlockPos pos) {
        return settler.level() instanceof ServerLevel level && player.level() == level
                && SettlerMenu.inReach(player, settler, Optional.of(clerk))
                && ClerkStorage.working(level, clerk, DayClock.dayTime(level))
                && ClerkUpgrades.blockWith(level, clerk, ClerkUpgrade.RECIPE).isPresent()
                && level.isLoaded(pos)
                // Looked up directly: this is asked every tick of the open window.
                && JobBlockSite.at(level, clerk).flatMap(site -> site.settlement().block(pos))
                        .filter(block -> block.jobType().category() == JobCategory.PRODUCING).isPresent();
    }
}
