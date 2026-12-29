package com.gilfort.civmod.improvement;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;

/**
 * Learning what another settler knows (vault {@code Systems/Job Improvements.md}), wherever it was taught: the next tier comes
 * at once, higher ones fill with the EXP of the Job, alongside what the EXP does otherwise. Both wait for the skill level the
 * tier needs, and the tier that comes at once also waits until the settler holds the Job. A settler gets one tier at once per
 * improvement, ever: whatever it is taught after that, by a book or a master, fills with EXP.
 */
public final class Learning {

    private Learning() {
    }

    /**
     * @param learner     a settler
     * @param job         a Job
     * @param improvement the id of an improvement
     * @param tier        a tier
     * @return whether the settler neither has the tier nor was taught it yet
     */
    public static boolean isNew(Settler learner, Job job, Identifier improvement, int tier) {
        SettlerImprovements own = learner.getImprovements();
        return Improvements.get(improvement, job).isPresent()
                && tier > Math.max(own.tier(job, improvement), own.lesson(job, improvement).map(SettlerImprovements.Lesson::tier).orElse(0));
    }

    /**
     * Teaches a settler an improvement up to a tier. Nothing happens unless it {@link #isNew is new}. A settler that never got
     * a tier of it at once is owed one, and gets it right away if it can.
     *
     * @param learner     the settler
     * @param job         the Job
     * @param improvement the id of the improvement
     * @param tier        the tier the teacher knows
     */
    public static void teach(Settler learner, Job job, Identifier improvement, int tier) {
        if (!isNew(learner, job, improvement, tier)) {
            return;
        }
        learner.getImprovements().setLesson(job, improvement, OptionalInt.of(tier));
        settle(learner);
    }

    /**
     * Gives the tiers owed at once whose Job the settler holds and whose skill level it has, and drops lessons that are
     * learned. To be called when the settler's Jobs or skill changed.
     *
     * @param learner the settler
     */
    public static void settle(Settler learner) {
        SettlerImprovements own = learner.getImprovements();
        own.snapshot().keySet().forEach(job -> own.lessons(job).forEach((id, lesson) -> {
            Optional<Improvement> improvement = Improvements.get(id, job);
            if (improvement.isEmpty()) {
                return;
            }
            Optional<Improvement.Tier> next = improvement.get().after(own.tier(job, id));
            if (lesson.owed() && own.tier(job, id) < lesson.tier() && learner.holds(job)
                    && next.filter(found -> learner.getSkills().get(job).level() >= found.minSkill()).isPresent()) {
                own.grant(job, id, improvement.get());
            }
            if (own.tier(job, id) >= lesson.tier()) {
                own.setLesson(job, id, OptionalInt.empty());
            }
        }));
    }

    /**
     * Counts the EXP of an action towards what the settler was taught in the Job: one improvement at a time, the lowest tier
     * first.
     *
     * @param learner      the settler
     * @param job          the Job the EXP is for
     * @param amount       the EXP of the action, without bonuses
     * @param bonusPercent the talent and education bonus in percent of the amount
     * @param researched   the improvement the EXP just went into as research, which does not get it twice
     */
    public static void learn(Settler learner, Job job, int amount, int bonusPercent, Optional<Identifier> researched) {
        settle(learner);
        if (amount <= 0) {
            return;
        }
        SettlerImprovements own = learner.getImprovements();
        int skill = learner.getSkills().get(job).level();
        own.lessons(job).entrySet().stream()
                .filter(entry -> !entry.getValue().owed() && researched.filter(entry.getKey()::equals).isEmpty())
                .filter(entry -> Improvements.get(entry.getKey(), job)
                        .flatMap(found -> found.after(own.tier(job, entry.getKey())))
                        .filter(next -> skill >= next.minSkill()).isPresent())
                .min(Comparator.<Map.Entry<Identifier, SettlerImprovements.Lesson>>comparingInt(entry -> own.tier(job, entry.getKey()))
                        .thenComparing(Map.Entry::getKey))
                .ifPresent(entry -> {
                    own.study(job, entry.getKey(), Improvements.get(entry.getKey()).orElseThrow(), amount * (100 + bonusPercent), skill,
                            entry.getValue().tier());
                    settle(learner);
                });
    }
}
