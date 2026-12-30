package com.gilfort.civmod.job;

import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.improvement.StudyShare;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * One study action of a Researcher (vault {@code Jobs/Researcher.md}): it takes the first of the {@link StudyMaterials}
 * that is switched on at the desk and lies in the collect inventory, uses it up unless the Researcher manages to keep it, pays
 * its EXP to the Researcher skill and on top the {@link StudyShare} into an improvement; now and then a surprise follows.
 * Nothing is studied once nothing is left to research.
 */
final class ResearcherStudy {

    private ResearcherStudy() {
    }

    private static Optional<StudyMaterial> next(ServerLevel level, JobBlockSite site) {
        return next(atHand(level, site), site);
    }

    /**
     * @param level   the level
     * @param settler the Researcher
     * @param site    its JobBlock
     * @return why nothing is studied, empty if the next action can be done
     */
    static Optional<JobStatus> idle(ServerLevel level, Settler settler, JobBlockSite site) {
        if (!StudyShare.hasTarget(settler)) {
            return Optional.of(JobStatus.NOTHING_TO_RESEARCH);
        }
        return next(level, site).isEmpty() ? Optional.of(JobStatus.MISSING_INPUTS) : Optional.empty();
    }

    /**
     * Studies one item, if there is one at hand and something left to research.
     *
     * @param level the level
     * @param shell the Settler Shell
     * @param job   the Researcher job
     * @param site  its JobBlock
     */
    static void study(ServerLevel level, SettlerWork shell, SettlerJob job, JobBlockSite site) {
        if (!StudyShare.hasTarget(shell.settler())) {
            return;
        }
        Stock atHand = atHand(level, site);
        next(atHand, site).ifPresent(material -> {
            int workingLevel = shell.effectiveLevel(job);
            if (level.getRandom().nextDouble() >= material.keepChance(workingLevel)) {
                atHand.take(material.resource(), 1);
            }
            shell.exp().gainByStudy(level, job, material.exp(), SettlementRules.skillCap(site.level()));
            StudyShare.pay(shell.settler(), material.exp() * StudyShare.percent(shell.settler(), workingLevel));
            if (shell.settler().getRandom().nextDouble() < material.surpriseChance()) {
                StudyShare.surprise(shell.settler()).ifPresent(shell.exp()::announceSurprise);
            }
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
