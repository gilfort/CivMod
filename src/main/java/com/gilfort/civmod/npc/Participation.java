package com.gilfort.civmod.npc;

import java.util.UUID;

import com.gilfort.civmod.settlement.SettlementData;

/**
 * The parts of work and settlement life a settler can be left out of, and the one answer to whether it takes part. It is
 * asked per part, because a settler can be left out of one and not of another: a visitor of an inn is left out of every
 * part, a child of every part but the needs.
 * <p>
 * Features of the visit itself (hiring, the visitor's own day, its beer) ask {@link Settler#isVisitor()}. Whether a settler
 * is away or homeless is a question of its own: a caller that cares asks it besides this one.
 */
public enum Participation {

    /** Holding a Job, helping as a Laborer and missions. */
    JOBS,
    /** The Need tiers. */
    NEEDS,
    /** Having its needs counted for the settlement's reputation, which draws visitors to its inns. */
    REPUTATION,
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
     * The same answer for a member of a settlement. A visitor is never a member, so no inn has to be searched: this is the one
     * to ask in a loop over the members.
     *
     * @param data   the dimension's settlement data
     * @param member the UUID of a member of a settlement
     * @return whether it takes part
     */
    public boolean includesMember(SettlementData data, UUID member) {
        return !memberStanding(data, member).leftOut(this);
    }

    /**
     * @param settler a settler (server side)
     * @return whether a player can dismiss it now: only a settler without a settlement can be
     */
    public static boolean canBeDismissed(Settler settler) {
        return settler.isHomeless() && DISMISSAL.includes(settler);
    }

    private static Standing standing(Settler settler) {
        if (settler.isVisitor()) {
            return Standing.VISITOR;
        }
        return settler.isChild() ? Standing.CHILD : Standing.SETTLER;
    }

    private static Standing standing(SettlementData data, UUID settler) {
        boolean visits = data.settlements().stream().anyMatch(settlement -> settlement.inn().visit(settler).isPresent());
        return visits ? Standing.VISITOR : memberStanding(data, settler);
    }

    private static Standing memberStanding(SettlementData data, UUID member) {
        return data.births().isChild(member) ? Standing.CHILD : Standing.SETTLER;
    }

    /** What sets a settler apart. A new kind is a constant here, its parts in {@link #leftOut} and a line in the {@code standing} methods. */
    private enum Standing {
        SETTLER, VISITOR, CHILD;

        boolean leftOut(Participation part) {
            return switch (this) {
                case SETTLER -> false;
                case VISITOR -> true;
                case CHILD -> part != NEEDS;
            };
        }
    }
}
