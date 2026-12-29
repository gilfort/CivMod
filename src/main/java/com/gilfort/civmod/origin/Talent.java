package com.gilfort.civmod.origin;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import com.gilfort.civmod.improvement.Learning;
import com.gilfort.civmod.improvement.Research;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.job.Apprenticeship;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.SettlementAchievements;
import com.gilfort.civmod.settlement.SettlementRoster;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The talent of a settler (vault {@code Systems/Settler Origin.md}): the upbringing favours one or two Base Jobs, and the
 * Specializations of those. A settler born in a settlement has no upbringing; it favours the one Job it inherited from a parent
 * ({@link Lineage#talent}), and the Specializations of that. A favoured Job gives extra EXP, and the first level-up in one
 * confirms the talent to the player. Whether the player may see it is the {@link com.gilfort.civmod.chronicle.Chronicle}'s flag.
 * A settler without an origin has no talent.
 * <p>
 * {@link #gainExp} is the one place where a settler gains skill EXP, so the talent bonus, the {@link Education} bonus, the
 * confirmation and the chronicle line of level 100 apply to every EXP path, live and caught up.
 */
public final class Talent {

    /**
     * What an EXP gain did.
     *
     * @param levels    the levels gained
     * @param exp       the whole EXP points granted: the amount with the bonuses and the carried fraction
     * @param confirmed whether this gain confirmed the talent for the first time (the caller shows the thought bubble)
     */
    public record Gain(int levels, int exp, boolean confirmed) {
    }

    private Talent() {
    }

    /**
     * @param settler a settler
     * @return the Jobs of its talent (the Base Jobs of its upbringing, or the inherited Job), empty if it has none
     */
    public static List<Job> talentJobs(Settler settler) {
        return talentIds(settler).stream().flatMap(id -> ModJobs.REGISTRY.getOptional(id).stream()).toList();
    }

    /**
     * @param settler a settler
     * @param job     a Job
     * @return whether the Job is one of the talent's Jobs or a Specialization of one
     */
    public static boolean favours(Settler settler, Job job) {
        List<Identifier> favoured = talentIds(settler);
        if (favoured.isEmpty()) {
            return false;
        }
        Optional<Job> candidate = Optional.of(job);
        while (candidate.isPresent()) {
            if (favoured.contains(candidate.get().id())) {
                return true;
            }
            candidate = candidate.get().parent();
        }
        return false;
    }

    /**
     * Gives a settler skill EXP, or research EXP if it researches in the Job: the bonus of a favoured Job and the one of its education level are added up, and the first level-up
     * in a favoured Job confirms the talent with a diary entry. The confirmation does not depend on whether anybody watches; the caller shows the thought bubble.
     *
     * @param settler the settler
     * @param job     the Job the EXP is for
     * @param amount  the EXP of the action, without bonuses
     * @param cap     the skill cap of the Job's JobBlock
     * @return the levels gained, the EXP granted and whether the talent was confirmed by this gain
     */
    public static Gain gainExp(Settler settler, Job job, int amount, int cap) {
        SkillRules rules = SkillRules.get();
        boolean favoured = favours(settler, job);
        int bonusPercent = (favoured ? rules.talentBonusPercent() : 0) + settler.getPast().education() * Education.EXP_PERCENT_PER_LEVEL;
        // An apprentice gets its share of what its master earns, judged by the skill the master has now.
        Apprenticeship.share(settler, job, amount);
        // While anything is researched or learned, a lump (an apprentice's owed EXP, missed guard duty) is paid point by
        // point, so it changes over at the same tier and skill boundaries as live work.
        int step = settler.getImprovements().studies(job) ? 1 : Math.max(amount, 1);
        int levels = 0;
        int exp = 0;
        for (int left = amount; left > 0; left -= step) {
            Gain gain = pay(settler, job, step, cap, rules, bonusPercent);
            levels += gain.levels();
            exp += gain.exp();
        }
        if (levels > 0) {
            SettlementRoster.record(settler);
            if (settler.getSkills().get(job).level() == SkillRules.MAX_LEVEL) {
                SettlementAchievements.writeFirst(settler, ModSettlementEntryTypes.LEVEL_100.get(), job);
            }
        }
        return new Gain(levels, exp, levels > 0 && favoured && confirm(settler, job));
    }

    /** The one place skill EXP goes through: research takes it before the skill does, learning gets it either way. */
    private static Gain pay(Settler settler, Job job, int amount, int cap, SkillRules rules, int bonusPercent) {
        Optional<Identifier> choice = settler.getImprovements().research(job);
        OptionalInt researched = Research.absorb(settler, job, amount, bonusPercent);
        if (researched.isPresent()) {
            Learning.learn(settler, job, amount, bonusPercent, choice);
            return new Gain(0, researched.getAsInt(), false);
        }
        SettlerSkills.Added added = settler.getSkills().addExp(job, amount, cap, rules, bonusPercent);
        // After the skill: a level reached now lets waiting knowledge in.
        Learning.learn(settler, job, amount, bonusPercent, Optional.empty());
        return new Gain(added.levels(), added.exp(), false);
    }

    /**
     * Builds the diary text of the confirmation: "I think working as a Lumberjack really suits me."
     *
     * @param params the id of the Job
     * @return the text
     */
    public static Component confirmationText(List<String> params) {
        return Component.translatable("diary.civmod.talent", ModJobs.indefiniteName(params.isEmpty() ? "" : params.get(0)));
    }

    private static boolean confirm(Settler settler, Job job) {
        if (settler.getPast().chronicle().talentConfirmed()) {
            return false;
        }
        settler.getPast().setChronicle(settler.getPast().chronicle().withTalentConfirmed());
        Diary.add(settler, ModDiaryEntryTypes.TALENT.get(), List.of(job.id().toString()));
        return true;
    }

    private static List<Identifier> talentIds(Settler settler) {
        Optional<Identifier> inherited = settler.getPast().lineage().flatMap(Lineage::talent);
        return inherited.map(List::of).orElseGet(() -> settler.getPast().origin().flatMap(SettlerOrigin::upbringing)
                .flatMap(id -> OriginData.race(settler.getRace()).flatMap(race -> race.upbringing(id)))
                .map(OriginEntry::jobs).orElse(List.of()));
    }
}
