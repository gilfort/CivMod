package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;

/**
 * The switches of the study materials at a Researcher's desk (vault {@code Jobs/Researcher.md}): every material is on until
 * the player turns it off in the JobBlock window. Saved with the JobBlock.
 */
public final class StudyMaterialSwitch {

    private StudyMaterialSwitch() {
    }

    /**
     * @param level    the level
     * @param jobBlock a JobBlock
     * @param material a study material
     * @return whether it is studied there (on without a JobBlock)
     */
    public static boolean isOn(ServerLevel level, BlockPos jobBlock, Item material) {
        return JobBlockSite.blockAt(level, jobBlock).map(block -> block.studies(material)).orElse(true);
    }

    /**
     * Switches a material. Switched off, what the Researcher of the desk has asked for or has held of it is given up at once.
     *
     * @param level    the level
     * @param jobBlock a JobBlock
     * @param material a study material
     * @param on       whether it is studied there
     * @return whether the switch changed
     */
    public static boolean set(ServerLevel level, BlockPos jobBlock, Item material, boolean on) {
        SettlementData data = SettlementData.get(level);
        Optional<SettlementBlock> block = data.settlementAt(jobBlock).flatMap(settlement -> settlement.block(jobBlock));
        if (block.isEmpty() || !block.get().setStudies(material, on)) {
            return false;
        }
        data.setDirty();
        if (!on) {
            ItemKey item = ItemKey.of(material);
            block.get().assignees().stream().filter(assignee -> assignee.job() == ModJobs.RESEARCHER.get())
                    .forEach(assignee -> ToolOrders.cancel(level, assignee.id(), item::equals));
        }
        return true;
    }
}
