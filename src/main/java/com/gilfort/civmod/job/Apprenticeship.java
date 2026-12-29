package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.improvement.Learning;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.Apprentices;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Apprenticeship (vault {@code Systems/Job Improvements.md}): an apprentice gets a share of the EXP its master earns, on top of
 * which the master's improvements are passed on, and leaves the place once there is nothing more to get. The master and the
 * apprentice need not be loaded together: what the master earns waits on the JobBlock ({@link Apprentices}).
 */
public final class Apprenticeship {

    /** An apprentice's share of its master's EXP. */
    public static final int EXP_PERCENT = 50;
    /** Its share of a master that is at the last skill level. */
    public static final int MASTERED_EXP_PERCENT = 100;
    /** Players within this distance of the JobBlock are told when an apprenticeship ends. */
    private static final double NOTIFY_DISTANCE = 32.0;

    private Apprenticeship() {
    }

    /**
     * Passes on EXP a settler earns to its apprentices, if it is the master of the Job; loaded ones get it at once.
     *
     * @param master the settler earning EXP
     * @param job    the Job
     * @param amount the EXP of the action, without bonuses
     */
    public static void share(Settler master, Job job, int amount) {
        if (amount <= 0 || !(master.level() instanceof ServerLevel level)) {
            return;
        }
        Optional<BlockPos> jobBlock = master.getWorkingJobs().stream().filter(held -> held.jobType() == job)
                .map(SettlerJob::jobBlock).findFirst();
        if (jobBlock.isEmpty()
                || Apprentices.master(level, jobBlock.get(), job).filter(found -> found.id().equals(master.getUUID())).isEmpty()) {
            return;
        }
        int percent = master.getSkills().get(job).level() >= SkillRules.MAX_LEVEL ? MASTERED_EXP_PERCENT : EXP_PERCENT;
        Apprentices.earn(level, jobBlock.get(), job, amount * percent, Apprentices.tiers(master, job)).forEach(id -> {
            if (level.getEntity(id) instanceof Settler apprentice && apprentice.isAlive()) {
                draw(level, apprentice, jobBlock.get());
            }
        });
    }

    /**
     * Gives an apprentice what is waiting for it: the master's improvements, then the EXP, which counts for them as well.
     *
     * @param level      the dimension
     * @param apprentice the apprentice
     * @param jobBlock   the JobBlock of its apprenticeship
     */
    public static void draw(ServerLevel level, Settler apprentice, BlockPos jobBlock) {
        Apprentices.take(level, jobBlock, apprentice.getUUID()).ifPresent(delivery -> {
            delivery.known().ifPresent(known -> known.forEach((id, tier) -> Learning.apprentice(apprentice, delivery.job(), id, tier)));
            apprentice.jobAt(jobBlock).filter(SettlerJob::apprentice).ifPresent(job -> {
                if (delivery.points() > 0) {
                    apprentice.getWork().gainExp(level, job, delivery.points(), SettlementRules.skillCap(JobBlockSite.levelAt(level, jobBlock)));
                }
            });
        });
    }

    /**
     * {@link #draw draws} for each apprenticeship of a settler and ends those with no master or nothing left to learn.
     *
     * @param level   the dimension
     * @param settler the settler
     */
    static void review(ServerLevel level, Settler settler) {
        for (SettlerJob job : settler.getJobs()) {
            if (!job.apprentice()) {
                continue;
            }
            draw(level, settler, job.jobBlock());
            if (Apprentices.master(level, job.jobBlock(), job.jobType()).isEmpty()) {
                end(level, settler, job, Component.translatable("civmod.apprentice.no_master", settler.getName(), job.jobType().displayName()));
            } else if (Apprentices.take(level, job.jobBlock(), settler.getUUID()).flatMap(Apprentices.Delivery::known)
                    .filter(known -> Apprentices.learnedAll(settler, job.jobType(), known)).isPresent()) {
                end(level, settler, job, Component.translatable("civmod.apprentice.done", settler.getName(), job.jobType().displayName()));
            }
        }
    }

    private static void end(ServerLevel level, Settler settler, SettlerJob job, Component message) {
        SettlementWorld.unassign(level, job.jobBlock(), settler.getUUID());
        Vec3 center = Vec3.atCenterOf(job.jobBlock());
        level.players().stream().filter(player -> player.distanceToSqr(center) <= NOTIFY_DISTANCE * NOTIFY_DISTANCE)
                .forEach(player -> player.sendOverlayMessage(message));
    }
}
