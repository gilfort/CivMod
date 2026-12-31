package com.gilfort.civmod.settlement;

import java.util.HashMap;
import java.util.List;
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
     * The master of an apprentice: of the settlers working its Job at the JobBlock who can still teach it something, the one
     * with the highest skill in the Job (the first assigned of several). A settler that is not loaded counts as the settlement
     * saw it last.
     *
     * @param level      the dimension
     * @param jobBlock   the JobBlock position
     * @param apprentice the apprentice
     * @return the master, empty if it is no apprentice there or nobody can teach it
     */
    public static Optional<SettlementBlock.Assignee> master(ServerLevel level, BlockPos jobBlock, UUID apprentice) {
        return JobBlockSite.at(SettlementData.get(level), jobBlock).flatMap(site -> site.block().apprentice(apprentice)
                .flatMap(entry -> teacher(level, site, entry.job(), apprentice)));
    }

    /**
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param job      a Job
     * @param learner  a settler
     * @return whether somebody working the Job at the JobBlock can teach the settler something
     */
    static boolean canLearn(ServerLevel level, BlockPos jobBlock, Job job, UUID learner) {
        return JobBlockSite.at(SettlementData.get(level), jobBlock).flatMap(site -> teacher(level, site, job, learner)).isPresent();
    }

    private static Optional<SettlementBlock.Assignee> teacher(ServerLevel level, JobBlockSite site, Job job, UUID learner) {
        Map<Identifier, Integer> learned = tiers(level, site.settlement(), learner, job);
        SettlementBlock.Assignee best = null;
        int bestSkill = -1;
        for (SettlementBlock.Assignee assignee : site.block().assignees()) {
            if (assignee.job() != job || tiers(level, site.settlement(), assignee.id(), job).entrySet().stream()
                    .noneMatch(entry -> entry.getValue() > learned.getOrDefault(entry.getKey(), 0))) {
                continue;
            }
            int skill = skill(level, site.settlement(), assignee);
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
        return settlement.rosterEntry(assignee.id()).map(entry -> entry.level(assignee.job().id())).orElse(0);
    }

    private static Map<Identifier, Integer> tiers(ServerLevel level, Settlement settlement, UUID id, Job job) {
        if (level.getEntity(id) instanceof Settler settler) {
            return tiers(settler, job);
        }
        return seen(settlement, id, job).map(RosterEntry.JobLevel::tiers).orElse(Map.of());
    }

    private static Optional<RosterEntry.JobLevel> seen(Settlement settlement, UUID id, Job job) {
        return settlement.rosterEntry(id).stream().flatMap(entry -> entry.jobs().stream())
                .filter(found -> found.job().equals(job.id())).findFirst();
    }

    /** The tiers a settler has of the improvements of a Job. */
    static Map<Identifier, Integer> tiers(Settler settler, Job job) {
        Map<Identifier, Integer> known = new HashMap<>();
        Improvements.forJob(job).keySet().forEach(id -> {
            int tier = settler.getImprovements().tier(job, id);
            if (tier > 0) {
                known.put(id, tier);
            }
        });
        return known;
    }

    static void add(SettlementData data, BlockPos jobBlock, Settler settler, Job job) {
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        block.putApprentice(new Apprentice(settler.getUUID(), settler.getName().getString(), job, 0));
        data.changed();
    }

    /**
     * Keeps EXP a master earned for its apprentices at a JobBlock until they receive it.
     *
     * @param level      the dimension
     * @param jobBlock   the JobBlock position
     * @param job        the Job
     * @param master     the settler that earned it
     * @param hundredths the EXP for each of its apprentices, in hundredths of a point
     * @return its apprentices of that Job there
     */
    public static List<UUID> earn(ServerLevel level, BlockPos jobBlock, Job job, UUID master, int hundredths) {
        SettlementData data = SettlementData.get(level);
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        List<Apprentice> learners = block.map(found -> found.apprentices().stream()
                        .filter(entry -> entry.job() == job && teaches(level, jobBlock, entry, master)).toList())
                .orElse(List.of());
        learners.forEach(entry -> block.orElseThrow()
                .putApprentice(new Apprentice(entry.id(), entry.name(), job, entry.owed() + hundredths)));
        if (!learners.isEmpty()) {
            data.changed();
        }
        return learners.stream().map(Apprentice::id).toList();
    }

    private static boolean teaches(ServerLevel level, BlockPos jobBlock, Apprentice apprentice, UUID master) {
        return master(level, jobBlock, apprentice.id()).filter(found -> found.id().equals(master)).isPresent();
    }

    /**
     * Hands an apprentice what is waiting for it: the whole points are taken, the rest stays.
     *
     * @param level    the dimension
     * @param jobBlock the JobBlock position
     * @param settler  the apprentice
     * @return what it gets, empty if it is no apprentice of that JobBlock
     */
    public static Optional<Delivery> take(ServerLevel level, BlockPos jobBlock, UUID settler) {
        SettlementData data = SettlementData.get(level);
        Optional<JobBlockSite> site = JobBlockSite.at(data, jobBlock);
        return site.flatMap(found -> found.block().apprentice(settler)).map(entry -> {
            Map<Identifier, Integer> known = master(level, jobBlock, settler)
                    .map(master -> tiers(level, site.orElseThrow().settlement(), master.id(), entry.job())).orElse(Map.of());
            if (entry.owed() >= 100) {
                site.orElseThrow().block().putApprentice(new Apprentice(entry.id(), entry.name(), entry.job(), entry.owed() % 100));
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
     * @param known  the tiers of its master, empty while nobody can teach it
     */
    public record Delivery(Job job, int points, Map<Identifier, Integer> known) {
    }

    /**
     * @param level  the dimension
     * @param master a settler
     * @param job    a job it holds
     * @return the factor its work speed in the job is multiplied with: below 1 while it is master of apprentices
     */
    public static double speedFactor(ServerLevel level, Settler master, SettlerJob job) {
        long apprentices = JobBlockSite.blockAt(SettlementData.get(level), job.jobBlock())
                .map(block -> block.apprentices().stream()
                        .filter(entry -> entry.job() == job.jobType() && teaches(level, job.jobBlock(), entry, master.getUUID())).count())
                .orElse(0L);
        return 1.0 - apprentices * MASTER_SLOWDOWN_PERCENT / 100.0;
    }
}
