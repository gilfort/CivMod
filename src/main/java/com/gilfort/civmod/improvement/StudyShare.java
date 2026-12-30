package com.gilfort.civmod.improvement;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/**
 * The Researcher's share (vault {@code Jobs/Researcher.md}): on top of its skill EXP, every study action puts a part of that
 * EXP into one improvement of one of the settler's jobs. No skill gets it, no master earns from it and nothing taught fills
 * from it. An improvement can take it while its next tier exists and the settler has the job skill for it.
 */
public final class StudyShare {

    /** The share in percent of the material's EXP. */
    public static final int PERCENT = 50;
    /** The share of a Researcher that works at the highest level. */
    public static final int MASTER_PERCENT = 75;
    /** The EXP a surprise puts into an improvement. */
    public static final int SURPRISE_EXP = 500;

    /**
     * What a surprise went into.
     *
     * @param job         the Job
     * @param improvement the id of the improvement
     */
    public record Surprise(Job job, Identifier improvement) {
    }

    private record Target(Job job, Identifier id, Improvement improvement) {
    }

    private StudyShare() {
    }

    /**
     * @param settler         the Researcher
     * @param researcherLevel the level it works at
     * @return the share in percent, with the points of its Deep Study tiers
     */
    public static int percent(Settler settler, int researcherLevel) {
        int tier = settler.getImprovements().tier(ModJobs.RESEARCHER.get(), Improvements.DEEP_STUDY);
        int deepStudy = tier * Improvements.get(Improvements.DEEP_STUDY).map(Improvement::percentPerTier).orElse(0);
        return (researcherLevel >= SkillRules.MAX_LEVEL ? MASTER_PERCENT : PERCENT) + deepStudy;
    }

    /**
     * @param settler a settler
     * @return whether there is anything left it can research in one of the jobs it works in
     */
    public static boolean hasTarget(Settler settler) {
        return !open(settler).isEmpty();
    }

    /**
     * Pays a share. The talent and education bonus of the advanced job and joint research come on top. What an improvement
     * cannot take goes to the next target; with none left it is lost.
     *
     * @param settler    the settler
     * @param hundredths the share in hundredths of a point, without bonuses
     */
    public static void pay(Settler settler, int hundredths) {
        long left = hundredths;
        for (List<Target> open = open(settler); left > 0 && !open.isEmpty(); open = open(settler)) {
            left = payInto(settler, target(settler, open), left);
        }
    }

    /**
     * Gives {@link #SURPRISE_EXP}, without bonuses, to one open improvement the settler did not choose. It fills every tier
     * of that one the skill allows; the rest is lost.
     *
     * @param settler the settler
     * @return what it went into, empty if there is no such improvement and the surprise is lost
     */
    public static Optional<Surprise> surprise(Settler settler) {
        SettlerImprovements improvements = settler.getImprovements();
        List<Target> unchosen = open(settler).stream().filter(target -> !isChosen(improvements, target)).toList();
        if (unchosen.isEmpty()) {
            return Optional.empty();
        }
        Target target = Util.getRandom(unchosen, settler.getRandom());
        payUpToRoom(settler, target, SURPRISE_EXP * 100L);
        return Optional.of(new Surprise(target.job(), target.id()));
    }

    /** Pays into one improvement and returns what it could not take, without bonuses again. */
    private static long payInto(Settler settler, Target target, long hundredths) {
        SettlerImprovements improvements = settler.getImprovements();
        int tier = improvements.tier(target.job(), target.id());
        long boosted = hundredths * (100 + Talent.bonusPercent(settler, target.job())) / 100;
        int minSkill = target.improvement().after(tier).orElseThrow().minSkill();
        if (Research.researchedByOthers(settler, target.job(), target.id(), tier, minSkill)) {
            boosted = boosted * (100 + Research.JOINT_BONUS_PERCENT) / 100;
        }
        long paid = payUpToRoom(settler, target, boosted);
        return boosted == 0 ? 0 : (boosted - paid) * hundredths / boosted;
    }

    /** Pays as much of it as the tiers the skill allows can take and returns that. */
    private static long payUpToRoom(Settler settler, Target target, long hundredths) {
        SettlerImprovements improvements = settler.getImprovements();
        int skill = settler.getSkills().get(target.job()).level();
        long paid = Math.min(hundredths, room(improvements.progress(target.job(), target.id()), target.improvement(), skill));
        improvements.study(target.job(), target.id(), target.improvement(), Math.toIntExact(paid), skill, Integer.MAX_VALUE);
        return paid;
    }

    /** The hundredths of a point that fill every tier the skill allows. */
    private static long room(SettlerImprovements.Progress progress, Improvement improvement, int skill) {
        long cost = -progress.exp();
        int tier = progress.tier();
        for (Optional<Improvement.Tier> next = improvement.after(tier); next.isPresent() && skill >= next.get().minSkill();
                next = improvement.after(++tier)) {
            cost += next.get().cost();
        }
        return Math.max(0, cost * 100 - progress.carry());
    }

    /**
     * One of the chosen improvements at random; without an open choice the drawn one, which is kept until its next tier is
     * done.
     */
    private static Target target(Settler settler, List<Target> open) {
        SettlerImprovements improvements = settler.getImprovements();
        List<Target> chosen = open.stream().filter(target -> isChosen(improvements, target)).toList();
        if (!chosen.isEmpty()) {
            return Util.getRandom(chosen, settler.getRandom());
        }
        Optional<Target> kept = improvements.drawn().flatMap(drawn -> open.stream()
                .filter(target -> drawn.equals(drawn(settler, target))).findFirst());
        return kept.orElseGet(() -> {
            Target target = Util.getRandom(open, settler.getRandom());
            improvements.setDrawn(Optional.of(drawn(settler, target)));
            return target;
        });
    }

    private static boolean isChosen(SettlerImprovements improvements, Target target) {
        return improvements.research(target.job()).filter(target.id()::equals).isPresent();
    }

    private static SettlerImprovements.Drawn drawn(Settler settler, Target target) {
        return new SettlerImprovements.Drawn(target.job(), target.id(), settler.getImprovements().tier(target.job(), target.id()));
    }

    private static List<Target> open(Settler settler) {
        return settler.getWorkingJobs().stream().map(SettlerJob::jobType).distinct()
                .flatMap(job -> Improvements.forJob(job).entrySet().stream()
                        .map(entry -> new Target(job, entry.getKey(), entry.getValue())))
                .filter(target -> target.improvement().after(settler.getImprovements().tier(target.job(), target.id()))
                        .filter(next -> settler.getSkills().get(target.job()).level() >= next.minSkill()).isPresent())
                .toList();
    }
}
