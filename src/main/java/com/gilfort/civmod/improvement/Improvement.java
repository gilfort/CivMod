package com.gilfort.civmod.improvement;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.JobImprovement;
import com.gilfort.civmod.job.SkillRules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Util;

/**
 * A job improvement as its data file {@code data/<namespace>/civmod_improvements/<name>.json} describes it (vault
 * {@code Systems/Job Improvements.md}).
 *
 * @param percentPerTier what one tier changes, in percent; what it changes is up to the code that asks for the tier. All tiers
 *                       together change at most 100 %, as a tier may take something away from a whole
 * @param tiers          the tiers in the order they are researched, the first is tier I
 * @param categories     the Job categories the improvement is for
 * @param jobs           further Jobs it is for, by id
 */
public record Improvement(int percentPerTier, List<Tier> tiers, List<JobCategory> categories, List<Identifier> jobs) {

    private static final Codec<JobCategory> CATEGORY = Codec.STRING.comapFlatMap(name -> {
        for (JobCategory category : JobCategory.values()) {
            if (category.name().equalsIgnoreCase(name)) {
                return DataResult.success(category);
            }
        }
        return DataResult.error(() -> "Unknown job category " + name);
    }, category -> category.name().toLowerCase(Locale.ROOT));

    /** The data file. */
    public static final Codec<Improvement> CODEC = RecordCodecBuilder.<Improvement>create(instance -> instance.group(
            ExtraCodecs.NON_NEGATIVE_INT.fieldOf("percent_per_tier").forGetter(Improvement::percentPerTier),
            Tier.CODEC.listOf(1, JobImprovement.MAX_TIERS).fieldOf("tiers").forGetter(Improvement::tiers),
            CATEGORY.listOf().optionalFieldOf("categories", List.of()).forGetter(Improvement::categories),
            Identifier.CODEC.listOf().optionalFieldOf("jobs", List.of()).forGetter(Improvement::jobs)
    ).apply(instance, Improvement::new)).validate(Improvement::checked);

    private static DataResult<Improvement> checked(Improvement improvement) {
        return (long) improvement.percentPerTier() * improvement.tiers().size() <= 100 ? DataResult.success(improvement)
                : DataResult.error(() -> "percent_per_tier " + improvement.percentPerTier() + " times " + improvement.tiers().size()
                        + " tiers is more than 100");
    }

    /**
     * One tier.
     *
     * @param cost     the EXP it takes
     * @param minSkill the job skill level needed to research it, 0 for none
     */
    public record Tier(int cost, int minSkill) {

        static final Codec<Tier> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ExtraCodecs.POSITIVE_INT.fieldOf("cost").forGetter(Tier::cost),
                Codec.intRange(0, SkillRules.MAX_LEVEL).optionalFieldOf("min_skill", 0).forGetter(Tier::minSkill)
        ).apply(instance, Tier::new));
    }

    /**
     * @param job a Job
     * @return whether the improvement is one of that Job's
     */
    public boolean isFor(Job job) {
        return categories.contains(job.category()) || jobs.contains(job.id());
    }

    /**
     * @param tier a tier the settler has, 0 for none
     * @return the tier to research next, empty after the last one
     */
    public Optional<Tier> after(int tier) {
        return tier < tiers.size() ? Optional.of(tiers.get(tier)) : Optional.empty();
    }

    /**
     * @param id the id of an improvement
     * @return its display name
     */
    public static Component name(Identifier id) {
        return Component.translatable(Util.makeDescriptionId("civmod_improvement", id));
    }
}
