package com.gilfort.civmod.job;

import com.gilfort.civmod.logistics.EnchantMark;

import net.minecraft.util.RandomSource;

/**
 * How many enchanted books the Enchanter puts on one piece (vault {@code Jobs/Enchanter.md}, 2026-12-12): a request of need
 * tier 4 gets job level / 20 books, a request of tier 5 job level / 10, and the player's one-time order a number at random
 * between both. A number below 1 is raised to 1 (job level / 20 is 0 below level 20).
 */
public final class EnchantPieceNumbers {

    /** A request of need tier 4 gets skill divided by this many books. */
    public static final int TIER_FOUR_DIVISOR = 20;
    /** A request of need tier 5 gets skill divided by this many books. */
    public static final int TIER_FIVE_DIVISOR = 10;

    private EnchantPieceNumbers() {
    }

    /**
     * @param mark   the mark of the request
     * @param skill  the Enchanter's skill level in the Job
     * @param random the source for the player's order
     * @return how many books the piece gets at most, at least 1
     */
    public static int books(EnchantMark mark, int skill, RandomSource random) {
        int low = skill / TIER_FOUR_DIVISOR;
        int high = skill / TIER_FIVE_DIVISOR;
        int books = switch (mark) {
            case TIER_5 -> high;
            case FROM_PLAYER -> low + random.nextInt(high - low + 1);
            case TIER_4, NONE -> low;
        };
        return Math.max(1, books);
    }
}
