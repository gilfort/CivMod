package com.gilfort.civmod.improvement;

import java.util.Optional;
import java.util.OptionalInt;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * Research: the EXP a settler would get for its skill goes into the improvement chosen for the Job instead. Settlers who
 * research the same tier together are faster.
 */
public final class Research {

    /** How much faster everyone is while at least two research the same tier, in percent of the EXP. */
    public static final int JOINT_BONUS_PERCENT = 20;

    private Research() {
    }

    /**
     * Takes skill EXP for the research of the Job, at the skill cap as well. Without a choice, or below the skill level the
     * next tier needs, the EXP is left to the skill.
     *
     * @param settler      the settler
     * @param job          the Job the EXP is for
     * @param amount       the EXP of the action, without bonuses
     * @param bonusPercent the talent and education bonus in percent of the amount
     * @return the points that went into the research, empty if the EXP is left to the skill
     */
    public static OptionalInt absorb(Settler settler, Job job, int amount, int bonusPercent) {
        Optional<Identifier> choice = settler.getImprovements().research(job);
        if (amount <= 0 || choice.isEmpty()) {
            return OptionalInt.empty();
        }
        Identifier id = choice.get();
        Optional<Improvement> improvement = Improvements.get(id).filter(found -> found.isFor(job));
        int tier = settler.getImprovements().tier(job, id);
        int skill = settler.getSkills().get(job).level();
        Optional<Improvement.Tier> next = improvement.flatMap(found -> found.after(tier));
        if (next.isEmpty() || skill < next.get().minSkill()) {
            return OptionalInt.empty();
        }
        int hundredths = amount * (100 + bonusPercent);
        if (researchedByOthers(settler, job, id, tier, next.get().minSkill())) {
            hundredths = hundredths * (100 + JOINT_BONUS_PERCENT) / 100;
        }
        return OptionalInt.of(settler.getImprovements().study(job, id, improvement.get(), hundredths, skill, Integer.MAX_VALUE));
    }

    /** Whether another loaded settler of the settlement holds the Job and researches the same tier of the improvement. */
    private static boolean researchedByOthers(Settler settler, Job job, Identifier id, int tier, int minSkill) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return false;
        }
        return SettlementData.get(level).settlement(settler.getSettlementId()).map(settlement -> settlement.members().stream()
                .anyMatch(member -> !member.equals(settler.getUUID()) && level.getEntity(member) instanceof Settler other && other.isAlive()
                        && other.getImprovements().research(job).filter(id::equals).isPresent()
                        && other.getImprovements().tier(job, id) == tier
                        && other.getSkills().get(job).level() >= minSkill
                        && other.getJobs().stream().anyMatch(held -> held.jobType() == job))).orElse(false);
    }
}
