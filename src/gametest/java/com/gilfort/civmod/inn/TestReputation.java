package com.gilfort.civmod.inn;

import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.server.level.ServerLevel;

/** The reputation of a settlement for the GameTests: in play it shows only through the number of visitors an inn expects. */
public final class TestReputation {

    private TestReputation() {
    }

    /**
     * @param level      the level
     * @param settlement a settlement, with every settler loaded
     * @return its reputation, 0 to 1
     */
    public static double of(ServerLevel level, Settlement settlement) {
        return Reputation.of(level, settlement);
    }
}
