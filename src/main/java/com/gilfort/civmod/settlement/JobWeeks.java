package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;

import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

/**
 * The good and bad weeks of a settlement (vault {@code Systems/Resource Collection Jobs.md}): every Job of {@link WeekRules}
 * has a schedule of its own. Per Job the settlement keeps the weeks that ran, as far back as catch-up looks, and as the last
 * one the next week to come. A week that starts gets its Settlement Chronicle line and draws the one after it.
 * <p>
 * The schedule is rolled forward up to the day that is asked for, so catch-up reads the week of a missed day also before the
 * morning was worked through. It costs one look per Job while nothing starts.
 */
public final class JobWeeks {

    private JobWeeks() {
    }

    /**
     * Rolls the schedule of a settlement forward: every week that has started by {@code day} gets its line, however many days
     * passed. A day before the last one asked for changes nothing.
     *
     * @param data       the settlement data
     * @param settlement the settlement
     * @param day        a settler day ({@link DayClock})
     * @param random     the random source of the draws
     */
    public static void advance(SettlementData data, Settlement settlement, long day, RandomSource random) {
        Rolling rolling = new Rolling(data, settlement, day, WeekRules.current(), random);
        rolling.rules().weekJobs().forEach(job -> advance(rolling, job));
    }

    /** One roll forward of a settlement's schedules up to a day, the same for every Job. */
    private record Rolling(SettlementData data, Settlement settlement, long day, WeekRules rules, RandomSource random) {
    }

    private static void advance(Rolling rolling, Identifier job) {
        List<JobWeek> own = rolling.settlement().weeks().getOrDefault(job, List.of());
        if (own.isEmpty() || own.getLast().startDay() <= rolling.day()) {
            roll(rolling, job);
        }
    }

    /**
     * @param data       the settlement data
     * @param settlement the settlement
     * @param job        a Job
     * @param day        a settler day, today or a missed one
     * @param random     the random source, for a schedule that has not reached the day yet
     * @return the week of the Job that runs on that day
     */
    public static Optional<JobWeek> running(SettlementData data, Settlement settlement, Job job, long day, RandomSource random) {
        // Only this Job's schedule: the work rules ask with every batch.
        WeekRules rules = WeekRules.current();
        if (!rules.hasWeeks(job.id())) {
            return Optional.empty();
        }
        advance(new Rolling(data, settlement, day, rules, random), job.id());
        return runningOn(settlement, job.id(), day);
    }

    /**
     * @param data       the settlement data
     * @param settlement the settlement
     * @param day        a settler day, today or a missed one
     * @param random     the random source, for a schedule that has not reached the day yet
     * @return the weeks that run on that day, in the order of their Job ids
     */
    public static List<JobWeek> running(SettlementData data, Settlement settlement, long day, RandomSource random) {
        advance(data, settlement, day, random);
        return WeekRules.current().weekJobs().stream().flatMap(job -> runningOn(settlement, job, day).stream()).toList();
    }

    /** Marks the start of a week as dealt with ({@link WeekAnnouncements}). */
    static void markAnnounced(SettlementData data, Settlement settlement, JobWeek week) {
        keep(data, settlement, week.job(), settlement.weeks().get(week.job()).stream()
                .map(own -> own.equals(week) ? own.asAnnounced() : own)
                .toList());
    }

    private static void keep(SettlementData data, Settlement settlement, Identifier job, List<JobWeek> own) {
        Map<Identifier, List<JobWeek>> weeks = new HashMap<>(settlement.weeks());
        weeks.put(job, List.copyOf(own));
        settlement.setWeeks(weeks);
        data.setDirty();
    }

    private static Optional<JobWeek> runningOn(Settlement settlement, Identifier job, long day) {
        return settlement.weeks().getOrDefault(job, List.of()).stream().filter(week -> week.runsOn(day)).findFirst();
    }

    /** Draws the weeks of one Job until the last one starts after {@code day}. */
    private static void roll(Rolling rolling, Identifier job) {
        SettlementData data = rolling.data();
        Settlement settlement = rolling.settlement();
        long day = rolling.day();
        WeekRules rules = rolling.rules();
        RandomSource random = rolling.random();
        List<JobWeek> own = new ArrayList<>(settlement.weeks().getOrDefault(job, List.of()));
        if (own.isEmpty()) {
            long interval = interval(rules, random);
            long first = data.foundingDay(settlement, day) + interval;
            // A schedule drawn late, as for a Job a datapack added, starts from today instead of the past.
            own.add(draw(job, first < day ? day + interval : first, rules, random));
        }
        while (own.getLast().startDay() <= day) {
            JobWeek started = own.getLast();
            SettlementEntryType type = started.good() ? ModSettlementEntryTypes.GOOD_WEEK.get() : ModSettlementEntryTypes.BAD_WEEK.get();
            SettlementChronicle.write(data, settlement, type, List.of(job.toString(), String.valueOf(started.length())), started.startDay());
            own.add(draw(job, started.endDay() + interval(rules, random), rules, random));
        }
        long oldest = day - CivModConfig.CATCH_UP_MAX_DAYS.get() - 1;
        own.removeIf(week -> week.endDay() <= oldest);
        keep(data, settlement, job, own);
    }

    private static long interval(WeekRules rules, RandomSource random) {
        return rules.minInterval() + random.nextInt(rules.maxInterval() - rules.minInterval() + 1);
    }

    private static JobWeek draw(Identifier job, long startDay, WeekRules rules, RandomSource random) {
        long length = rules.minDays() + random.nextInt(rules.maxDays() - rules.minDays() + 1);
        boolean good = random.nextDouble() < rules.goodShare();
        return new JobWeek(job, startDay, startDay + length, good, good ? rules.doubleChance() : -rules.lossChance());
    }
}
