package com.gilfort.civmod.settlement;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * The apprentice places of the JobBlocks (vault {@code Systems/JobBlock.md}, {@code Systems/Job Improvements.md}): who teaches
 * whom, what the master knows, and what is waiting for an apprentice. What an apprentice does with it is in
 * {@code job.Apprenticeship}.
 */
public final class Apprentices {

    /** How much work speed each apprentice takes off its master. */
    public static final int MASTER_SLOWDOWN_PERCENT = 10;

    private Apprentices() {
    }

    /**
     * The master of a Job at a JobBlock: of the settlers working it there, the one with the highest skill in it (the first
     * assigned of several). The skill of a settler that is not loaded is the one the settlement saw last.
     *
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param job      the Job
     * @return the master, empty if nobody works that Job there
     */
    public static Optional<SettlementBlock.Assignee> master(ServerLevel level, BlockPos jobBlock, Job job) {
        Optional<JobBlockSite> site = JobBlockSite.at(SettlementData.get(level), jobBlock);
        SettlementBlock.Assignee best = null;
        int bestSkill = -1;
        for (SettlementBlock.Assignee assignee : site.map(found -> found.block().assignees()).orElse(java.util.List.of())) {
            if (assignee.job() != job) {
                continue;
            }
            int skill = skill(level, site.orElseThrow().settlement(), assignee);
            if (skill > bestSkill) {
                best = assignee;
                bestSkill = skill;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int skill(ServerLevel level, Settlement settlement, SettlementBlock.Assignee assignee) {
        if (level.getEntity(assignee.id()) instanceof Settler settler) {
            return settler.getSkills().get(assignee.job()).level();
        }
        return settlement.rosterEntry(assignee.id()).stream().flatMap(entry -> entry.jobs().stream())
                .filter(found -> found.job().equals(assignee.job().id()))
                .mapToInt(RosterEntry.JobLevel::level).findFirst().orElse(0);
    }

    /**
     * @param master a settler
     * @param job    a Job
     * @return the tiers it has of the improvements of the Job
     */
    public static Map<Identifier, Integer> tiers(Settler master, Job job) {
        Map<Identifier, Integer> known = new HashMap<>();
        Improvements.forJob(job).keySet().forEach(id -> {
            int tier = master.getImprovements().tier(job, id);
            if (tier > 0) {
                known.put(id, tier);
            }
        });
        return known;
    }

    /** @return the tiers of the master of a Job at a JobBlock, empty while there is no loaded master */
    static Optional<Map<Identifier, Integer>> knownTiers(ServerLevel level, BlockPos jobBlock, Job job) {
        return master(level, jobBlock, job)
                .flatMap(master -> level.getEntity(master.id()) instanceof Settler loaded ? Optional.of(tiers(loaded, job)) : Optional.empty());
    }

    /**
     * @param apprentice a settler
     * @param job        a Job
     * @param known      the tiers of a master
     * @return whether the settler has all of them
     */
    public static boolean learnedAll(Settler apprentice, Job job, Map<Identifier, Integer> known) {
        return known.entrySet().stream().allMatch(entry -> apprentice.getImprovements().tier(job, entry.getKey()) >= entry.getValue());
    }

    static void add(SettlementData data, BlockPos jobBlock, Settler settler, Job job) {
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        block.putApprentice(new Apprentice(settler.getUUID(), settler.getName().getString(), job, 0, Optional.empty()));
        data.changed();
    }

    /**
     * Keeps EXP a master earned for its apprentices at a JobBlock until they receive it, with what the master knows now.
     *
     * @param level      the dimension
     * @param jobBlock   the JobBlock position
     * @param job        the Job
     * @param hundredths the EXP for each apprentice, in hundredths of a point
     * @param known      the tiers of the master
     * @return the apprentices of that Job there
     */
    public static java.util.List<UUID> earn(ServerLevel level, BlockPos jobBlock, Job job, int hundredths, Map<Identifier, Integer> known) {
        SettlementData data = SettlementData.get(level);
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        java.util.List<Apprentice> learners = block.map(found -> found.apprentices().stream().filter(entry -> entry.job() == job).toList())
                .orElse(java.util.List.of());
        learners.forEach(entry -> block.orElseThrow()
                .putApprentice(new Apprentice(entry.id(), entry.name(), job, entry.owed() + hundredths, Optional.of(known))));
        if (!learners.isEmpty()) {
            data.changed();
        }
        return learners.stream().map(Apprentice::id).toList();
    }

    /**
     * Hands an apprentice what is waiting for it: the whole points are taken, the rest stays. What the master knows is looked
     * up again if it is loaded.
     *
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param settler  the apprentice
     * @return what it gets, empty if it is no apprentice of that JobBlock
     */
    public static Optional<Delivery> take(ServerLevel level, BlockPos jobBlock, UUID settler) {
        SettlementData data = SettlementData.get(level);
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        return block.flatMap(found -> found.apprentice(settler)).map(entry -> {
            Optional<Map<Identifier, Integer>> known = knownTiers(level, jobBlock, entry.job()).or(entry::known);
            if (entry.owed() >= 100 || !known.equals(entry.known())) {
                block.orElseThrow().putApprentice(new Apprentice(entry.id(), entry.name(), entry.job(), entry.owed() % 100, known));
                data.changed();
            }
            return new Delivery(entry.job(), entry.owed() / 100, known);
        });
    }

    /**
     * What an apprentice receives.
     *
     * @param job    the Job it learns
     * @param points EXP the master earned for it
     * @param known  the tiers of the master, empty before anybody saw them
     */
    public record Delivery(Job job, int points, Optional<Map<Identifier, Integer>> known) {
    }

    /**
     * @param level  the dimension
     * @param master a settler
     * @param job    a job it holds
     * @return the factor its work speed in the job is multiplied with: below 1 while it is master of apprentices
     */
    public static double speedFactor(ServerLevel level, Settler master, SettlerJob job) {
        long apprentices = JobBlockSite.blockAt(SettlementData.get(level), job.jobBlock())
                .map(block -> block.apprentices().stream().filter(entry -> entry.job() == job.jobType()).count()).orElse(0L);
        if (apprentices == 0 || master(level, job.jobBlock(), job.jobType()).filter(found -> found.id().equals(master.getUUID())).isEmpty()) {
            return 1.0;
        }
        return 1.0 - apprentices * MASTER_SLOWDOWN_PERCENT / 100.0;
    }
}
