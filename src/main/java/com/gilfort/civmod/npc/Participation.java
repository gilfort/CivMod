package com.gilfort.civmod.npc;

import java.util.UUID;

import com.gilfort.civmod.settlement.SettlementData;

/**
 * The parts of work and settlement life a settler can be left out of, and the one answer to whether it takes part. It is
 * asked per part, because a settler can be left out of one and not of another; today only a visitor of an inn is left out,
 * and of every part.
 * <p>
 * Features of the visit itself (hiring, the visitor's own day, its beer) ask {@link Settler#isVisitor()}. Whether a settler
 * is away or homeless is a question of its own: a caller that cares asks it besides this one.
 */
public enum Participation {

    /** Holding a Job, helping as a Laborer and missions. */
    JOBS,
    /** The Need tiers. */
    NEEDS,
    /** The Tavern evening: a seat, its points, a place in the crowd as a member. */
    TAVERN,
    /** Leaving the settlement to forage. */
    FORAGING,
    /** Taking damage; a source that bypasses invulnerability hurts everybody. */
    DAMAGE,
    /** Being picked by mobs, and with that fleeing and calling the Guards. */
    TARGETING,
    /** Being dismissed by a player. */
    DISMISSAL;

    /**
     * @param settler a settler (server side)
     * @return whether it takes part
     */
    public boolean includes(Settler settler) {
        return !standing(settler).leftOut(this);
    }

    /**
     * The same answer where only the saved data is at hand: the settler may be unloaded.
     *
     * @param data    the dimension's settlement data
     * @param settler a settler's UUID
     * @return whether it takes part
     */
    public boolean includes(SettlementData data, UUID settler) {
        return !standing(data, settler).leftOut(this);
    }

    /**
     * @param settler a settler (server side)
     * @return whether a player can dismiss it now: only a settler without a settlement can be
     */
    public static boolean canBeDismissed(Settler settler) {
        return settler.isHomeless() && DISMISSAL.includes(settler);
    }

    private static Standing standing(Settler settler) {
        return settler.isVisitor() ? Standing.VISITOR : Standing.SETTLER;
    }

    private static Standing standing(SettlementData data, UUID settler) {
        boolean visits = data.settlements().stream().anyMatch(settlement -> settlement.inn().visit(settler).isPresent());
        return visits ? Standing.VISITOR : Standing.SETTLER;
    }

    /** What sets a settler apart. A new kind is a constant here, its parts in {@link #leftOut} and a line in both {@code standing} methods. */
    private enum Standing {
        SETTLER, VISITOR;

        boolean leftOut(Participation part) {
            return switch (this) {
                case SETTLER -> false;
                case VISITOR -> true;
            };
        }
    }
}
