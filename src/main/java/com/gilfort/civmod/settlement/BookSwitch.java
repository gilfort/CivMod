package com.gilfort.civmod.settlement;

import java.util.Optional;

import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The switch of the Enchanter's book making at its JobBlock (vault {@code Jobs/Enchanter.md}): on until the player turns it
 * off in the JobBlock window. It is kept in the Enchanter's library of the JobBlock and saved with it, so it belongs to the
 * block, not to a settler.
 */
public final class BookSwitch {

    private BookSwitch() {
    }

    /**
     * @param level    the level
     * @param jobBlock a JobBlock
     * @return whether the Enchanter makes books at it (on without a JobBlock or a switch)
     */
    public static boolean isOn(ServerLevel level, BlockPos jobBlock) {
        return JobBlockSite.blockAt(level, jobBlock).map(block -> !block.booksOff(ModJobs.ENCHANTER.get())).orElse(true);
    }

    /**
     * @param level    the level
     * @param jobBlock a JobBlock
     * @param on       whether the Enchanter makes books at it
     * @return whether the switch changed
     */
    public static boolean set(ServerLevel level, BlockPos jobBlock, boolean on) {
        SettlementData data = SettlementData.get(level);
        Optional<SettlementBlock.Library> library = JobBlockSite.blockAt(data, jobBlock).map(block -> block.library(ModJobs.ENCHANTER.get()));
        if (library.isEmpty() || library.get().booksOff() == !on) {
            return false;
        }
        library.get().setBooksOff(!on);
        data.setDirty();
        return true;
    }
}
