package com.gilfort.civmod.ownership;

import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;

/**
 * A kind of team that can make a player a member of a settlement (vault {@code Systems/Settlement.md}, "Ownership follows existing
 * teams"). The vanilla scoreboard teams are one source; a mod that has teams of its own adds another with
 * {@link Ownership#addTeamSource}. The callers of {@link Ownership} do not change.
 */
public interface TeamSource {

    /**
     * Asked every time somebody tries to change a settlement; it must be cheap and must not load anything.
     *
     * @param server      the server
     * @param founderId   the id of the settlement's founder
     * @param founderName the founder's name as the server knows it now, the name stored with the settlement when it knows none
     * @param other       the player who acts, never the founder
     * @return whether the player is in the same team as the founder
     */
    boolean inFoundersTeam(MinecraftServer server, UUID founderId, String founderName, Player other);
}
