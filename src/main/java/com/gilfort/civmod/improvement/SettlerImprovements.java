package com.gilfort.civmod.improvement;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gilfort.civmod.api.Job;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * What a settler has learned, is learning and is researching, per Job (vault {@code Systems/Job Improvements.md}). It belongs to the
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
     * Knowledge of an improvement the settler was taught and does not have yet ({@link Learning}).
     *
     * @param tier  the highest tier it was taught
     * @param owed  whether the tier it gets at once is still to come
     */
    public record Lesson(int tier, boolean owed) {

        static final Codec<Lesson> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ExtraCodecs.POSITIVE_INT.fieldOf("tier").forGetter(Lesson::tier),
                Codec.BOOL.optionalFieldOf("owed", false).forGetter(Lesson::owed)
        ).apply(instance, Lesson::new));
    }

    /** Told about every tier a settler gains. */
    public interface TierListener {

        /**
         * @param job         the Job
         * @param improvement the id of the improvement
         * @param tier        the tier the settler has now
         */
        void reached(Job job, Identifier improvement, int tier);
    }

    /**
     * The state of one Job.
     *
     * @param research     the improvement the player chose, empty if none
     * @param improvements the progress per improvement
     * @param lessons      what the settler was taught and does not have yet, per improvement
     * @param apprenticed  the improvements a master has passed on to it before: they owe it no further tier at once
     */
    public record Learned(Optional<Identifier> research, Map<Identifier, Progress> improvements, Map<Identifier, Lesson> lessons,
            Set<Identifier> apprenticed) {

        private static final Learned NONE = new Learned(Optional.empty(), Map.of(), Map.of(), Set.of());

        static final Codec<Learned> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.optionalFieldOf("research").forGetter(Learned::research),
                Codec.unboundedMap(Identifier.CODEC, Progress.CODEC).optionalFieldOf("improvements", Map.of()).forGetter(Learned::improvements),
                Codec.unboundedMap(Identifier.CODEC, Lesson.CODEC).optionalFieldOf("lessons", Map.of()).forGetter(Learned::lessons),
                Identifier.CODEC.listOf().optionalFieldOf("apprenticed", List.of()).forGetter(learned -> List.copyOf(learned.apprenticed()))
        ).apply(instance, (research, improvements, lessons, apprenticed) -> new Learned(research, improvements, lessons, Set.copyOf(apprenticed))));

        /** Copies the collections. */
        public Learned {
            improvements = Map.copyOf(improvements);
            lessons = Map.copyOf(lessons);
            apprenticed = Set.copyOf(apprenticed);
        }

        private Learned with(Identifier id, Progress progress, Optional<Identifier> choice) {
            Map<Identifier, Progress> changed = new HashMap<>(improvements);
            changed.put(id, progress);
            return new Learned(choice, changed, lessons, apprenticed);
        }

        private Learned with(Identifier id, Optional<Lesson> lesson) {
            Map<Identifier, Lesson> changed = new HashMap<>(lessons);
            lesson.ifPresentOrElse(found -> changed.put(id, found), () -> changed.remove(id));
            return new Learned(research, improvements, changed, apprenticed);
        }
    }

    /** Saved form. */
    public static final Codec<Map<Job, Learned>> CODEC = Codec.unboundedMap(Job.CODEC, Learned.CODEC);

    private final Map<Job, Learned> jobs = new HashMap<>();
    private final TierListener listener;

    /**
     * @param listener told about every tier gained, however it was gained
     */
    public SettlerImprovements(TierListener listener) {
        this.listener = listener;
    }

    /**
     * @param job         a Job
     * @param improvement the id of an improvement
     * @return what the settler was taught of it and does not have yet, empty if nothing
     */
    public Optional<Lesson> lesson(Job job, Identifier improvement) {
        return Optional.ofNullable(learned(job).lessons().get(improvement));
    }

    void setLesson(Job job, Identifier improvement, Optional<Lesson> lesson) {
        jobs.put(job, learned(job).with(improvement, lesson));
    }

    boolean apprenticed(Job job, Identifier improvement) {
        return learned(job).apprenticed().contains(improvement);
    }

    void setApprenticed(Job job, Identifier improvement) {
        Learned before = learned(job);
        Set<Identifier> changed = new HashSet<>(before.apprenticed());
        changed.add(improvement);
        jobs.put(job, new Learned(before.research(), before.improvements(), before.lessons(), changed));
    }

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
        int before = tier(job, improvement);
        jobs.put(job, learned(job).with(improvement, progress, research(job)));
        if (progress.tier() > before) {
            listener.reached(job, improvement, progress.tier());
        }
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
        jobs.put(job, new Learned(choice, learned(job).improvements(), learned(job).lessons(), learned(job).apprenticed()));
        return true;
    }

    /**
     * Adds EXP to an improvement, from research or from learning. Every tier up to {@code upTo} that is paid for and whose skill
     * level the settler has is completed, the rest carries over; after the last tier a choice to research it is dropped.
     *
     * @param job         the Job
     * @param id          the id of the improvement
     * @param improvement the improvement
     * @param hundredths  the EXP in hundredths of a point
     * @param skillLevel  the settler's skill level in the Job
     * @param upTo        the highest tier this EXP may complete
     * @return the whole points added
     */
    int study(Job job, Identifier id, Improvement improvement, int hundredths, int skillLevel, int upTo) {
        Progress before = progress(job, id);
        int earned = hundredths + before.carry();
        int tier = before.tier();
        int exp = before.exp() + earned / 100;
        Optional<Improvement.Tier> next = improvement.after(tier);
        while (tier < upTo && next.isPresent() && exp >= next.get().cost() && skillLevel >= next.get().minSkill()) {
            exp -= next.get().cost();
            next = improvement.after(++tier);
        }
        store(job, id, improvement, next.isPresent() ? new Progress(tier, exp, earned % 100) : new Progress(tier, 0, 0));
        return earned / 100;
    }

    /** Gives the next tier at once; the EXP paid towards it is gone with it. */
    void grant(Job job, Identifier id, Improvement improvement) {
        store(job, id, improvement, new Progress(tier(job, id) + 1, 0, 0));
    }

    private void store(Job job, Identifier id, Improvement improvement, Progress progress) {
        boolean done = improvement.after(progress.tier()).isEmpty();
        set(job, id, progress);
        if (done && research(job).filter(id::equals).isPresent()) {
            choose(job, Optional.empty());
        }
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

    Map<Identifier, Lesson> lessons(Job job) {
        return learned(job).lessons();
    }

    private Learned learned(Job job) {
        return jobs.getOrDefault(job, Learned.NONE);
    }
}
