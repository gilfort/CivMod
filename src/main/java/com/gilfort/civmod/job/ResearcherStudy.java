package com.gilfort.civmod.job;

import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * One study action of a Researcher (vault {@code Jobs/Researcher.md}): it takes the first of the {@link StudyMaterials}
 * that is switched on at the desk and lies in the collect inventory, uses it up unless the Researcher manages to keep it, and pays its EXP to the
 * Researcher skill.
 */
final class ResearcherStudy {

    private ResearcherStudy() {
    }

    /**
     * @param level the level
     * @param site  the Researcher's JobBlock
     * @return the material the next action studies, empty if there is none at hand
     */
    static Optional<StudyMaterial> next(ServerLevel level, JobBlockSite site) {
        return next(atHand(level, site), site);
    }

    /**
     * Studies one item, if there is one at hand.
     *
     * @param level the level
     * @param shell the Settler Shell
     * @param job   the Researcher job
     * @param site  its JobBlock
     */
    static void study(ServerLevel level, SettlerWork shell, SettlerJob job, JobBlockSite site) {
        Stock atHand = atHand(level, site);
        next(atHand, site).ifPresent(material -> {
            if (level.getRandom().nextDouble() >= material.keepChance(shell.effectiveLevel(job))) {
                atHand.take(material.resource(), 1);
            }
            shell.exp().gainByStudy(level, job, material.exp(), SettlementRules.skillCap(site.level()));
        });
    }

    private static Optional<StudyMaterial> next(Stock atHand, JobBlockSite site) {
        Map<ItemResource, Long> held = atHand.entries();
        return StudyMaterials.all().stream().filter(material -> site.block().studies(material.item()) && held.containsKey(material.resource()))
                .findFirst();
    }

    private static Stock atHand(ServerLevel level, JobBlockSite site) {
        return ClerkStorage.stock(level, site.collect(), true);
    }
}
