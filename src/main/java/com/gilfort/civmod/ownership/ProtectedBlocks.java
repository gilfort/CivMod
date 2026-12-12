package com.gilfort.civmod.ownership;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.block.SettlementLanternBlock;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;

/**
 * The blocks a stranger cannot break (vault {@code Systems/Settlement.md}, decisions of 2026-12-11): the Center Block and every
 * other JobBlock, the Settlement Lanterns and the gravestones of the settlement's settlers. Every other block stays breakable.
 * Only a player's break is stopped: explosions, a removed support block, hoppers and commands are left alone. The check runs when a
 * player breaks one of these blocks and at no other time.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
final class ProtectedBlocks {

    private ProtectedBlocks() {
    }

    // First, so that later handlers of a break (they skip a cancelled event) do not act on a block that stays.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    static void onBreak(BreakBlockEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getPlayer() instanceof ServerPlayer player)) {
            return;
        }
        Optional<Settlement> owner = ownerOf(level, event.getPos(), event.getState());
        if (owner.isPresent() && !Ownership.mayManageOrTell(level, owner.get(), player)) {
            event.setCanceled(true);
            event.setNotifyClient(true);
        }
    }

    /** The settlement that protects the block, empty for a block that is not protected or belongs to no settlement. */
    private static Optional<Settlement> ownerOf(ServerLevel level, BlockPos pos, BlockState state) {
        Block block = state.getBlock();
        if (block instanceof JobBlock) {
            return SettlementData.get(level).settlementAt(pos);
        }
        if (block instanceof SettlementLanternBlock) {
            return SettlementData.get(level).extensionSettlement(pos);
        }
        if (block instanceof GravestoneBlock && level.getBlockEntity(pos) instanceof GravestoneBlockEntity stone) {
            return stone.grave().map(FallenSettler::settlementId).flatMap(id -> SettlementData.get(level).settlement(id));
        }
        return Optional.empty();
    }
}
