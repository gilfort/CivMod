package com.gilfort.civmod.ownership;

import java.util.Optional;

import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * The ownership rule for a JobBlock, looked up by its position (spec #490, ticket #494): the window, the menu buttons, the
 * slots and the items used on the block ask here, so each does not look up the settlement itself. A JobBlock that belongs to
 * no settlement is open to everyone, like a settlement without a founder. Runs when a player acts, never per tick.
 */
public final class JobBlockAccess {

    private JobBlockAccess() {
    }

    private static Optional<Settlement> settlementOf(ServerLevel level, BlockPos jobBlock) {
        return SettlementData.get(level).settlementAt(jobBlock);
    }

    /**
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param viewer   the player
     * @return the access of the player to the windows of the block
     */
    public static WindowAccess of(ServerLevel level, BlockPos jobBlock, Player viewer) {
        return settlementOf(level, jobBlock).map(settlement -> WindowAccess.of(level, settlement, viewer)).orElse(WindowAccess.FULL);
    }

    /**
     * Asks whether a player may change the block (its window, its slots, its level, its Ledgers) and tells a stranger why not.
     *
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param player   the player who acts
     * @return whether the player may; when not, a player of a connection has been told with an action bar message
     */
    public static boolean mayChangeOrTell(ServerLevel level, BlockPos jobBlock, Player player) {
        Optional<Settlement> settlement = settlementOf(level, jobBlock);
        if (settlement.isEmpty()) {
            return true;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            return Ownership.mayManageOrTell(level, settlement.get(), serverPlayer);
        }
        return Ownership.mayManage(level, settlement.get(), player);
    }
}
