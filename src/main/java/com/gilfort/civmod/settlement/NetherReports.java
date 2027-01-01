package com.gilfort.civmod.settlement;

import java.util.List;

import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** What the players of a settlement hear about its Netherminers (vault {@code Jobs/Netherminer.md}). */
public final class NetherReports {

    private NetherReports() {
    }

    /**
     * A Netherminer came back severely injured. The word is the Administrator's: a settlement without a settler in that
     * Job stays silent.
     *
     * @param level      the settlement's dimension
     * @param settlement the settlement
     * @param name       the Netherminer's name
     * @param online     the players who are online; those who may manage the settlement hear it
     */
    public static void severelyInjured(ServerLevel level, Settlement settlement, Component name, List<ServerPlayer> online) {
        boolean administered = settlement.blocks().stream().flatMap(block -> block.assignees().stream())
                .anyMatch(assignee -> assignee.job() == ModJobs.ADMINISTRATOR.get());
        if (!administered) {
            return;
        }
        Component line = Component.translatable("civmod.nether.severely_injured", name);
        online.stream().filter(player -> Ownership.mayManage(level, settlement, player)).forEach(player -> player.sendSystemMessage(line));
    }
}
