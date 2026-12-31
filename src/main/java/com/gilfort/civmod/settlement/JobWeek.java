package com.gilfort.civmod.settlement;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;

/**
 * A good or bad week of a Job in a settlement (vault {@code Systems/Resource Collection Jobs.md}). Its chance is kept as drawn,
 * so a datapack change never rewrites a week.
 *
 * @param job      the id of the Job
 * @param startDay the first settler day of the week ({@link DayClock}); it starts at 06:00
 * @param endDay   the first day after it
 * @param good     whether it is a good week
 * @param chance   what it adds to the double drop chance of a gathered stack: positive in a good week, negative in a bad one
 * @param announced whether the morning of its first day has been through it ({@link WeekAnnouncements})
 */
public record JobWeek(Identifier job, long startDay, long endDay, boolean good, double chance, boolean announced) {

    /** Save codec. */
    static final Codec<JobWeek> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("job").forGetter(JobWeek::job),
            Codec.LONG.fieldOf("start").forGetter(JobWeek::startDay),
            Codec.LONG.fieldOf("end").forGetter(JobWeek::endDay),
            Codec.BOOL.fieldOf("good").forGetter(JobWeek::good),
            Codec.DOUBLE.fieldOf("chance").forGetter(JobWeek::chance),
            Codec.BOOL.optionalFieldOf("announced", false).forGetter(JobWeek::announced)
    ).apply(instance, JobWeek::new));

    /** A week nothing has been said about yet. */
    public JobWeek(Identifier job, long startDay, long endDay, boolean good, double chance) {
        this(job, startDay, endDay, good, chance, false);
    }

    /** This week with its start dealt with. */
    JobWeek asAnnounced() {
        return new JobWeek(job, startDay, endDay, good, chance, true);
    }

    /**
     * @param day a settler day
     * @return whether the week runs on that day
     */
    public boolean runsOn(long day) {
        return startDay <= day && day < endDay;
    }

    /**
     * @param today a day the week runs on
     * @return the days it still runs, today included: 1 on its last day
     */
    public long daysLeft(long today) {
        return endDay - today;
    }

    /**
     * @return how many days the week lasts
     */
    public long length() {
        return endDay - startDay;
    }
}
