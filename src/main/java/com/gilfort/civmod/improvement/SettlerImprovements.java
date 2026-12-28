package com.gilfort.civmod.improvement;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * What a settler has learned and is researching, per Job (vault {@code Systems/Job Improvements.md}). It belongs to the
 * settler, so it stays through a job change.
 */
public final class SettlerImprovements {

    /**
     * One improvement of a Job.
     *
     * @param tier  the tier the settler has, 0 for none
     * @param exp   EXP towards the next tier; it stays when the settler researches something else
     * @param carry hundredths of a point not yet paid out
     */
    public record Progress(int tier, int exp, int carry) {

        /** Nothing yet. */
        public static final Progress NONE = new Progress(0, 0, 0);

        static final Codec<Progress> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("tier", 0).forGetter(Progress::tier),
                ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("exp", 0).forGetter(Progress::exp),
                Codec.intRange(0, 99).optionalFieldOf("carry", 0).forGetter(Progress::carry)
        ).apply(instance, Progress::new));
    }

    /**
     * The state of one Job.
     *
     * @param research     the improvement the player chose, empty if none
     * @param improvements the progress per improvement
     */
    public record Learned(Optional<Identifier> research, Map<Identifier, Progress> improvements) {

        private static final Learned NONE = new Learned(Optional.empty(), Map.of());

        static final Codec<Learned> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.optionalFieldOf("research").forGetter(Learned::research),
                Codec.unboundedMap(Identifier.CODEC, Progress.CODEC).optionalFieldOf("improvements", Map.of()).forGetter(Learned::improvements)
        ).apply(instance, Learned::new));

        /** Copies the map. */
        public Learned {
            improvements = Map.copyOf(improvements);
        }

        private Learned with(Identifier id, Progress progress, Optional<Identifier> choice) {
            Map<Identifier, Progress> changed = new HashMap<>(improvements);
            changed.put(id, progress);
            return new Learned(choice, changed);
        }
    }

    /** Saved form. */
    public static final Codec<Map<Job, Learned>> CODEC = Codec.unboundedMap(Job.CODEC, Learned.CODEC);

    private final Map<Job, Learned> jobs = new HashMap<>();

    /**
     * @param job         a Job
     * @param improvement the id of an improvement
     * @return the tier and progress the settler has in it
     */
    public Progress progress(Job job, Identifier improvement) {
        return learned(job).improvements().getOrDefault(improvement, Progress.NONE);
    }

    /**
     * @param job         a Job
     * @param improvement the id of an improvement
     * @return the tier the settler has, 0 for none
     */
    public int tier(Job job, Identifier improvement) {
        return progress(job, improvement).tier();
    }

    /**
     * @param job a Job
     * @return the improvement chosen for research, empty if none
     */
    public Optional<Identifier> research(Job job) {
        return learned(job).research();
    }

    /**
     * Sets tier and progress of an improvement.
     *
     * @param job         a Job
     * @param improvement the id of an improvement
     * @param progress    the new state
     */
    public void set(Job job, Identifier improvement, Progress progress) {
        jobs.put(job, learned(job).with(improvement, progress, research(job)));
    }

    /**
     * Chooses what to research for a Job.
     *
     * @param job    the Job
     * @param choice the improvement, empty to research nothing
     * @return whether it was taken: false for an improvement the Job does not have or one at its last tier
     */
    public boolean choose(Job job, Optional<Identifier> choice) {
        if (choice.isPresent()) {
            Identifier id = choice.get();
            if (!Improvements.get(id).filter(found -> found.isFor(job) && found.after(tier(job, id)).isPresent()).isPresent()) {
                return false;
            }
        }
        jobs.put(job, new Learned(choice, learned(job).improvements()));
        return true;
    }

    /**
     * Adds research EXP to an improvement. Every tier that is paid for and whose skill level the settler has is completed,
     * the rest carries over to the next one; after the last tier the choice is dropped.
     *
     * @param job         the Job
     * @param id          the id of the improvement
     * @param improvement the improvement
     * @param hundredths  the EXP in hundredths of a point
     * @param skillLevel  the settler's skill level in the Job
     * @return the whole points added
     */
    int study(Job job, Identifier id, Improvement improvement, int hundredths, int skillLevel) {
        Progress before = progress(job, id);
        int earned = hundredths + before.carry();
        int tier = before.tier();
        int exp = before.exp() + earned / 100;
        Optional<Improvement.Tier> next = improvement.after(tier);
        while (next.isPresent() && exp >= next.get().cost() && skillLevel >= next.get().minSkill()) {
            exp -= next.get().cost();
            next = improvement.after(++tier);
        }
        Progress after = next.isPresent() ? new Progress(tier, exp, earned % 100) : new Progress(tier, 0, 0);
        jobs.put(job, learned(job).with(id, after, next.isPresent() ? research(job) : Optional.empty()));
        return earned / 100;
    }

    /**
     * @return a copy of everything (saving)
     */
    public Map<Job, Learned> snapshot() {
        return Map.copyOf(jobs);
    }

    /**
     * @param saved saved state
     */
    public void restore(Map<Job, Learned> saved) {
        jobs.clear();
        jobs.putAll(saved);
    }

    private Learned learned(Job job) {
        return jobs.getOrDefault(job, Learned.NONE);
    }
}
