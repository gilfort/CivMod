package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.CorpseWindow;
import com.gilfort.civmod.npc.Graves;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.server.level.ServerLevel;

/**
 * Which dead settler an Undertaker goes for next (vault {@code Jobs/Undertaker.md}). It reads the record of the dead of the
 * settlement and nothing else: no entity, block or member is scanned, and no chunk is loaded.
 */
final class DeadTargets {

    private DeadTargets() {
    }

    /**
     * The oldest corpse the Undertaker can go for: it lies in a loaded chunk, inside the border or up to
     * {@value UndertakerRules#FETCH_RANGE_PAST_BORDER_BLOCKS} blocks past it, its window still runs, and no other Undertaker that
     * is on its way to it. A claim of a settler that is gone, does not work as an Undertaker or is not on its way to this corpse is
     * ignored, so a claim that was never taken back cannot keep a corpse from the others.
     *
     * @param level      the level
     * @param settlement the settlement of the Undertaker
     * @param undertaker the UUID of the Undertaker; its own claim does not keep it from the corpse
     * @param skipped    the dead settlers the Undertaker gave up on today
     * @return the corpse, empty when there is none to fetch
     */
    static Optional<DeadEntry> nextCorpse(ServerLevel level, Settlement settlement, UUID undertaker, Predicate<UUID> skipped) {
        long today = DayClock.day(level);
        int windowDays = CorpseRules.get().windowDays();
        return settlement.dead().entries().stream()
                .filter(entry -> entry.state() == DeadState.CORPSE)
                .filter(entry -> !skipped.test(entry.settler()))
                .filter(entry -> !CorpseWindow.isOver(CorpseWindow.endDay(entry.deathDay(), windowDays), today))
                .filter(entry -> level.isLoaded(entry.pos()))
                .filter(entry -> !claimedByAnother(level, entry, undertaker))
                .filter(entry -> UndertakerRules.inFetchRange(JobAssignments.distancePastBorder(settlement, entry.pos())))
                .min(Comparator.comparingLong(DeadEntry::deathDay));
    }

    /**
     * The oldest grave the Undertaker can go for: its Gravestone stands in a loaded chunk, inside the border or up to
     * {@value UndertakerRules#FETCH_RANGE_PAST_BORDER_BLOCKS} blocks past it, its window still runs (a memorial is left alone), and no
     * other Undertaker is on its way to it (a claim of one that is not is ignored). The record is only an index: whether the Gravestone holds a settler is found
     * out when the Undertaker is there.
     *
     * @param level      the level
     * @param settlement the settlement of the Undertaker
     * @param undertaker the UUID of the Undertaker; its own claim does not keep it from the grave
     * @param skipped    the dead settlers whose graves the Undertaker gave up on today
     * @return the grave, empty when there is none to visit
     */
    static Optional<DeadEntry> nextGrave(ServerLevel level, Settlement settlement, UUID undertaker, Predicate<UUID> skipped) {
        return settlement.dead().entries().stream()
                .filter(entry -> entry.state() == DeadState.GRAVE)
                .filter(entry -> !skipped.test(entry.settler()))
                .filter(entry -> Graves.daysLeft(level, entry.deathDay()) > 0)
                .filter(entry -> level.isLoaded(entry.pos()))
                .filter(entry -> !claimedByAnother(level, entry, undertaker))
                .filter(entry -> UndertakerRules.inFetchRange(JobAssignments.distancePastBorder(settlement, entry.pos())))
                .min(Comparator.comparingLong(DeadEntry::deathDay));
    }

    /**
     * @param level      the level
     * @param entry      a dead settler on the record
     * @param undertaker the UUID of the Undertaker that asks
     * @return whether another Undertaker is on its way to it; a claim of an Undertaker that is gone or is not on its way to this dead
     *         settler (it was saved on the way and started over) is ignored
     */
    static boolean claimedByAnother(ServerLevel level, DeadEntry entry, UUID undertaker) {
        return entry.claim().filter(claimer -> !claimer.equals(undertaker)).filter(claimer -> goesTo(level, claimer, entry.settler())).isPresent();
    }

    private static boolean goesTo(ServerLevel level, UUID settler, UUID dead) {
        return level.getEntity(settler) instanceof Settler found && found.isAlive()
                && found.getWorkingJobs().stream().anyMatch(job -> job.jobType() == ModJobs.UNDERTAKER.get())
                && found.getWork().undertakerLoop().goesTo(dead);
    }
}
