package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.XpGain;

import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;

/**
 * The XP counter of a settler (vault {@code Systems/Settler XP.md}): vanilla-style experience in points, no levels, no
 * cap, independent of the EXP in {@link SettlerSkills}. It goes with the settler; what repairs tools never reaches it
 * ({@link SettlerTools#mend}). Whole XP items leave it ({@link #takeItems}), so it holds less than one item's worth after
 * every gain; the rest is lost with the settler.
 */
public final class SettlerXp {

    private int points;
    /** The fraction of a point catch-up has earned so far; a few points at most, so it is not saved. */
    private double expectedRest;

    /**
     * @param job       a Job's {@code xp} list ({@link JobBalancing#xp}), if a pack set one
     * @param byDefault the XP the Job's profile gives for the action
     * @param produced  what the action produced
     * @return the gains of the action: the list's matching entries, which add up, in place of the default
     */
    static List<XpGain> gains(Optional<List<XpEntry>> job, XpGain byDefault, List<ItemStack> produced) {
        return job.map(entries -> entries.stream().filter(entry -> entry.matches(produced)).map(XpEntry::gain).toList()).orElse(List.of(byDefault));
    }

    /**
     * @return the XP collected, in points
     */
    public int points() {
        return points;
    }

    /**
     * @param saved saved points
     */
    public void restore(int saved) {
        points = saved;
    }

    /**
     * The whole points some gains give now.
     *
     * @param gains    the gains
     * @param random   the random source
     * @param expected whether to add the expected XP instead of rolling (catch-up); fractions carry over to the next call
     * @return the points
     */
    int take(List<XpGain> gains, RandomSource random, boolean expected) {
        if (!expected) {
            return gains.stream().mapToInt(gain -> gain.roll(random)).sum();
        }
        expectedRest += gains.stream().mapToDouble(XpGain::expected).sum();
        int whole = (int) expectedRest;
        expectedRest -= whole;
        return whole;
    }

    /**
     * @param amount points for the counter; the counter stops at the int limit
     */
    void store(int amount) {
        points = (int) Math.min((long) points + amount, Integer.MAX_VALUE);
    }

    /**
     * Takes the whole XP items out of the counter.
     *
     * @param itemPoints the points one XP item carries; with 0 or less nothing is taken (a pack can switch the item off)
     * @return how many whole items the counter held; their points are gone, the rest stays
     */
    int takeItems(int itemPoints) {
        if (itemPoints <= 0) {
            return 0;
        }
        int items = points / itemPoints;
        points -= items * itemPoints;
        return items;
    }
}
