package com.gilfort.civmod.api;

import java.util.List;

import org.jetbrains.annotations.ApiStatus;

import com.gilfort.civmod.job.SkillRules;

import net.minecraft.resources.Identifier;

/**
 * A job improvement an add-on registers in {@link CivModApi#improvements} (vault {@code Systems/Job Improvements.md}). A
 * settler researches it tier by tier in the Jobs it is for, like one of CivMod's own. CivMod applies no effect for it: the
 * add-on asks {@link CivModApi#improvementTier} and does in its own code what a tier changes.
 * <p>
 * Its name is the lang key {@code civmod_improvement.<namespace>.<name>}, and the tooltip of the settler window reads
 * {@code civmod_improvement.<namespace>.<name>.description}. A data pack replaces the whole registration with its file
 * {@code data/<namespace>/civmod_improvements/<name>.json}.
 *
 * @param tiers      the tiers in the order they are researched, the first is tier I; 1 to {@value #MAX_TIERS}
 * @param categories the Job categories the improvement is for
 * @param jobs       further Jobs it is for, by id
 */
@ApiStatus.Experimental
public record JobImprovement(List<Tier> tiers, List<JobCategory> categories, List<Identifier> jobs) {

    /** The most tiers an improvement may have. */
    public static final int MAX_TIERS = 10;

    /**
     * One tier.
     *
     * @param cost     the EXP it takes
     * @param minSkill the job skill level needed to research it, 0 for none
     */
    public record Tier(int cost, int minSkill) {

        /**
         * @throws IllegalArgumentException if the cost is not positive or no skill level can reach the minimum
         */
        public Tier {
            if (cost < 1 || minSkill < 0 || minSkill > SkillRules.MAX_LEVEL) {
                throw new IllegalArgumentException("A tier needs a positive cost and a skill level of 0 to " + SkillRules.MAX_LEVEL
                        + ": " + cost + ", " + minSkill);
            }
        }
    }

    /**
     * @throws IllegalArgumentException if there is no tier or more than {@value #MAX_TIERS}
     */
    public JobImprovement {
        tiers = List.copyOf(tiers);
        categories = List.copyOf(categories);
        jobs = List.copyOf(jobs);
        if (tiers.isEmpty() || tiers.size() > MAX_TIERS) {
            throw new IllegalArgumentException("An improvement needs 1 to " + MAX_TIERS + " tiers: " + tiers.size());
        }
    }
}
