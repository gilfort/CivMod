package com.gilfort.civmod.ownership;

import java.util.UUID;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;

/** The vanilla scoreboard teams, which list their players by name. */
final class VanillaTeams implements TeamSource {

    @Override
    public boolean inFoundersTeam(MinecraftServer server, UUID founderId, String founderName, Player other) {
        PlayerTeam founders = server.getScoreboard().getPlayersTeam(founderName);
        return founders != null && founders.getPlayers().contains(other.getScoreboardName());
    }
}
