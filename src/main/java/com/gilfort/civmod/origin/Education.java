package com.gilfort.civmod.origin;

import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.util.RandomSource;

/**
 * The education level of a settler (vault {@code Systems/Children.md}, {@code Systems/JobSkill Level.md}): 0 to
 * {@value #MAX_LEVEL}, kept for good. A child earns it at school, a recruit brings a little with it, and each level gives
 * more skill EXP.
 */
public final class Education {

    /** The highest education level. */
    public static final int MAX_LEVEL = 5;
    /** The extra skill EXP per education level, in percent of the EXP of an action. */
    public static final int EXP_PERCENT_PER_LEVEL = 10;
    /** The highest level a recruit arrives with. */
    public static final int MAX_ARRIVAL_LEVEL = 2;

    private Education() {
    }

    /**
     * The level a recruit brings (a hired visitor, a pilgrim, a converted Villager): 0 to {@value #MAX_ARRIVAL_LEVEL}, each as
     * likely. Starting settlers and spawn eggs get none, a born child starts at 0.
     *
     * @param settler the recruit
     * @param random  the random source
     */
    public static void arrive(Settler settler, RandomSource random) {
        settler.getPast().setEducation(random.nextInt(MAX_ARRIVAL_LEVEL + 1));
    }

    /**
     * The roll after a counted school day: a success raises the level by 1. A settler at {@value #MAX_LEVEL} rolls nothing.
     *
     * @param pupil        the child
     * @param teacherLevel the level its Teacher worked at
     * @param random       the random source
     */
    public static void schoolDay(Settler pupil, int teacherLevel, RandomSource random) {
        SettlerPast past = pupil.getPast();
        if (past.education() >= MAX_LEVEL) {
            return;
        }
        // A child made without a birth has no disposition: it learns like one with the lowest.
        int disposition = past.origin().flatMap(SettlerOrigin::lineage).map(Lineage::disposition).orElse(Lineage.MIN_DISPOSITION);
        if (random.nextDouble() < ChildRules.get().schoolRoll().chance(teacherLevel, disposition)) {
            past.setEducation(past.education() + 1);
        }
    }
}
