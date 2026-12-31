package com.gilfort.civmod.job;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntConsumer;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.RosterEntry;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;

/**
 * The work EXP an Administrator adds for its settlement (vault {@code Jobs/Administrator.md}): skill level /
 * {@value AdministratorDuty#SKILL_LEVELS_PER_PERCENT} percent during its shift, the highest level only. It is read from the
 * settlement's Roster, so an unloaded Administrator counts as it was last seen.
 */
public final class AdministratorBonus {

    private AdministratorBonus() {
    }

    /**
     * @param settler a settler about to get work EXP
     * @param job     the Job the EXP is for
     * @return the percent the settlement's Administrators add to it now
     */
    public static int percent(Settler settler, Job job) {
        return settler.level() instanceof ServerLevel level ? percentAt(level, settler, job, GrantClock.now(level)) : 0;
    }

    /**
     * Grants EXP earned over a span of time in the parts that have the same bonus, each at a time of its part.
     *
     * @param settler the settler
     * @param job     the Job the EXP is for
     * @param earned  the time in which the EXP was earned
     * @param amount  the EXP of the whole span
     * @param grant   grants a part of it
     */
    static void splitByPercent(Settler settler, Job job, ClockSpan earned, int amount, IntConsumer grant) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return;
        }
        Map<Integer, Part> parts = new LinkedHashMap<>();
        int shared = 0;
        long from = earned.from();
        long to = earned.to();
        // Shifts and time windows change on whole hours.
        for (long start = from, end; start < to; start = end) {
            end = Math.min(to, (Math.floorDiv(start, DayClock.HOUR_TICKS) + 1) * DayClock.HOUR_TICKS);
            int upToEnd = (int) (amount * (end - from) / (to - from));
            parts.merge(percentAt(level, settler, job, start), new Part(start, upToEnd - shared),
                    (part, more) -> new Part(part.clock(), part.amount() + more.amount()));
            shared = upToEnd;
        }
        parts.values().stream().filter(part -> part.amount() > 0)
                .forEach(part -> GrantClock.at(part.clock(), () -> grant.accept(part.amount())));
    }

    /**
     * A stretch of the clock.
     *
     * @param from the clock value at which it begins
     * @param to   the clock value at which it ends
     */
    record ClockSpan(long from, long to) {
    }

    /** EXP with one bonus: a time at which it applies and how much. */
    private record Part(long clock, int amount) {
    }

    private static int percentAt(ServerLevel level, Settler settler, Job job, long clock) {
        long dayTime = DayClock.dayTime(clock);
        int others = SettlementData.get(level).settlement(settler.getSettlementId())
                .map(settlement -> onDuty(settlement, settler.getUUID(), dayTime)).orElse(0);
        // EXP for administering is earned on duty by definition. In any other Job the settler is not administering.
        int own = job == ModJobs.ADMINISTRATOR.get() ? settler.getSkills().get(job).level() : 0;
        return Math.max(others, own) / AdministratorDuty.SKILL_LEVELS_PER_PERCENT;
    }

    /**
     * @param settlement a settlement
     * @return the percent its best Administrator adds during a shift, as the Settlement tab shows it
     */
    public static int percentOf(Settlement settlement) {
        return settlement.members().stream().flatMap(member -> settlement.rosterEntry(member).stream())
                .filter(entry -> entry.administration().isPresent())
                .mapToInt(AdministratorBonus::level).max().orElse(0) / AdministratorDuty.SKILL_LEVELS_PER_PERCENT;
    }

    /** The highest level of the other members that are on duty at a day time. */
    private static int onDuty(Settlement settlement, UUID except, long dayTime) {
        return settlement.members().stream().filter(member -> !member.equals(except))
                .flatMap(member -> settlement.rosterEntry(member).stream())
                .filter(entry -> entry.administration()
                        .filter(post -> !post.away() && AdministratorDuty.inShift(post.window(), dayTime)).isPresent())
                .mapToInt(AdministratorBonus::level).max().orElse(0);
    }

    private static int level(RosterEntry entry) {
        return entry.level(ModJobs.ADMINISTRATOR.get().id());
    }
}
