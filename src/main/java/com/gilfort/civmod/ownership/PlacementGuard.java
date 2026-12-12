package com.gilfort.civmod.ownership;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Where a stranger cannot place a JobBlock (vault {@code Systems/Settlement.md}, decisions of 2026-12-11): into the reach or the
 * exclusion zone of a settlement, which is where the block would join the settlement or wait unconnected in it. A Center Block of a
 * stranger counts the same: in the zone of a settlement in its days of grace it would revive it, so it is refused as well. Outside
 * every zone a player places as before, and a Center Block there founds a settlement.
 * <p>
 * The check runs when a player places a JobBlock and at no other time. Members, operators, fake players and settlements without a
 * founder follow {@link Ownership#mayManage}; blocks placed without a player (commands, structures, dispensers) are not looked at.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class PlacementGuard {

    private PlacementGuard() {
    }

    // Before the settlement's own checks of a Center Block, so that a stranger hears the ownership message and nothing else.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onPlace(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof ServerPlayer player)
                || !(event.getPlacedBlock().getBlock() instanceof JobBlock block)) {
            return;
        }
        if (!mayPlace(level, SettlementData.get(level), event.getPos(), block.centerRace().isPresent(), player)) {
            event.setCanceled(true);
        }
    }

    /**
     * @param level  the dimension
     * @param data   the settlement data of the dimension
     * @param pos    where the JobBlock would stand
     * @param center whether it is a Center Block
     * @param player the placing player
     * @return whether the player may place it; when not, the player has been told whose settlement it is
     */
    public static boolean mayPlace(ServerLevel level, SettlementData data, BlockPos pos, boolean center, ServerPlayer player) {
        Optional<Settlement> zone = center ? SettlementManager.settlementZoneAt(data, pos) : SettlementManager.settlementForJobBlock(data, pos);
        return zone.isEmpty() || Ownership.mayManageOrTell(level, zone.get(), player);
    }
}
