package com.gilfort.civmod.compat.ftbteams;

import java.util.UUID;

import com.gilfort.civmod.ownership.TeamSource;

import dev.ftb.mods.ftbteams.api.FTBTeamsAPI;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;

/**
 * The FTB Teams team of the settlement's founder. A player who shares it is a member. Everybody is in a team in FTB Teams: a player
 * who joined no party sits alone in their personal team, so a founder without a party has nobody to share it with and manages
 * alone. FTB Teams keeps its teams by player id, so a founder who is offline still counts. This class names FTB Teams types, so
 * only create it after checking that the mod is loaded (see {@link FtbTeamsCompat}).
 */
final class FtbTeamsSource implements TeamSource {

    @Override
    public boolean inFoundersTeam(MinecraftServer server, UUID founderId, String founderName, Player other) {
        FTBTeamsAPI.API api = FTBTeamsAPI.api();
        return api.isManagerLoaded() && api.getManager().arePlayersInSameTeam(founderId, other.getUUID());
    }
}
