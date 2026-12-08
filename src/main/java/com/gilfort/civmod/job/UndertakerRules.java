package com.gilfort.civmod.job;

import net.minecraft.SharedConstants;
import net.minecraft.util.Mth;

/**
 * The level numbers of the Undertaker as pure functions (vault {@code Jobs/Undertaker.md}). The settler's skill level from 1
 * to 100 sets the chance to keep a Totem, the walking speed bonus and the extra hearts; the Mortuary's level only scales the
 * EXP. The numbers come from {@link UndertakerNumbers}.
 */
public final class UndertakerRules {

    /** The lowest and the highest skill level, which the numbers of a datapack name. */
    private static final int LOWEST_SKILL = 1;
    /** How far past the border of its settlement an Undertaker still goes for a dead settler, in blocks. */
    public static final double FETCH_RANGE_PAST_BORDER_BLOCKS = 64.0;

    private UndertakerRules() {
    }

    /**
     * @param blocksPastBorder how far a corpse lies beyond the border of the settlement, 0 or less inside it
     * @return whether an Undertaker goes for it: inside the border, or up to {@value #FETCH_RANGE_PAST_BORDER_BLOCKS} blocks past it
     */
    static boolean inFetchRange(double blocksPastBorder) {
        return blocksPastBorder <= FETCH_RANGE_PAST_BORDER_BLOCKS;
    }

    /**
     * @param chancePercent the chance to keep the Totem, in percent ({@link #keepChancePercent})
     * @param rollPercent   a roll from 0 up to, not including, 100
     * @return whether the Undertaker keeps the Totem
     */
    static boolean keepsTotem(double chancePercent, double rollPercent) {
        return rollPercent < chancePercent;
    }

    /**
     * @param skill   the Undertaker's skill level
     * @param numbers the Undertaker's numbers
     * @return the chance to keep a Totem at a revival, in percent: so much per skill level, up to a cap
     */
    static double keepChancePercent(int skill, UndertakerNumbers numbers) {
        UndertakerNumbers.KeepChance keep = numbers.keepChanceOrDefault();
        return Math.min(keep.maxPercent(), keep.percentPerLevel() * clamp(skill));
    }

    /**
     * @param skill   the Undertaker's skill level
     * @param numbers the Undertaker's numbers
     * @return the walking speed bonus while it fetches or carries a dead settler, in percent, linear in the skill level
     */
    static double speedBonusPercent(int skill, UndertakerNumbers numbers) {
        return bySkill(skill, numbers.speedBonusPercentOrDefault());
    }

    /**
     * @param skill   the Undertaker's skill level
     * @param numbers the Undertaker's numbers
     * @return the extra hearts it gets as absorption while it fetches or carries a dead settler, linear in the skill level
     *         and rounded to a whole heart
     */
    static int extraHearts(int skill, UndertakerNumbers numbers) {
        return (int) Math.round(bySkill(skill, numbers.extraHeartsOrDefault()));
    }

    /**
     * @param numbers the Undertaker's numbers
     * @return how long the ceremony takes, in ticks, at every level
     */
    static int ceremonyTicks(UndertakerNumbers numbers) {
        return numbers.ceremonySecondsOrDefault() * SharedConstants.TICKS_PER_SECOND;
    }

    private static double bySkill(int skill, UndertakerNumbers.BySkill range) {
        double progress = (double) (clamp(skill) - LOWEST_SKILL) / (SkillRules.MAX_LEVEL - LOWEST_SKILL);
        return range.atSkill1() + (range.atSkill100() - range.atSkill1()) * progress;
    }

    private static int clamp(int skill) {
        return Mth.clamp(skill, LOWEST_SKILL, SkillRules.MAX_LEVEL);
    }
}
