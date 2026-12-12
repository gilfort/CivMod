package com.gilfort.civmod.ownership;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.gilfort.civmod.origin.Rescuer;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.common.util.FakePlayer;

/**
 * Who manages a settlement (spec #490; vault {@code Systems/Settlement.md}, decisions of 2026-12-11). A player is a <b>member</b> of
 * a settlement, and manages it, when one of these holds; everybody else is a <b>stranger</b>:
 * <ul>
 * <li>the settlement has no recorded founder (placed by a command, a structure, a dispenser, or an older save): it is open to
 * everyone;</li>
 * <li>the player is an operator (permission level game masters), whatever the game mode;</li>
 * <li>the player is a fake player of another mod;</li>
 * <li>the player is the founder, or in the founder's team in any {@link TeamSource}.</li>
 * </ul>
 * Only the founder is stored ({@code Settlement.origins().founder()}). The team is looked up when somebody acts, so a settlement
 * follows its founder into a new team. The check does a name lookup and a map read and runs on player actions only, never per tick.
 * <p>
 * A window or an action asks one question: {@link #mayManageOrTell} (refuses with an action bar message) or, for a greyed button,
 * {@link #mayManage}. {@link #founderName} gives the name for the "Managed by ..." header.
 */
public final class Ownership {

    /** The translation key of the refusal; its one argument is the founder's name. */
    public static final String REFUSED_KEY = "civmod.ownership.refused";

    private static final List<TeamSource> TEAM_SOURCES = new CopyOnWriteArrayList<>(List.of(new VanillaTeams()));

    private Ownership() {
    }

    /**
     * Adds a kind of team that makes players members. Call it once on mod setup; there is no way to take a source away.
     *
     * @param source the team source
     */
    public static void addTeamSource(TeamSource source) {
        TEAM_SOURCES.add(source);
    }

    /**
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @param player     the player who wants to change it
     * @return whether the player is a member of the settlement (see the class description)
     */
    public static boolean mayManage(ServerLevel level, Settlement settlement, Player player) {
        Optional<Rescuer> founder = settlement.origins().founder();
        if (founder.isEmpty() || player instanceof FakePlayer || Commands.LEVEL_GAMEMASTERS.check(player.permissions())
                || founder.get().player().equals(player.getUUID())) {
            return true;
        }
        MinecraftServer server = level.getServer();
        String founderName = currentName(server, founder.get());
        return TEAM_SOURCES.stream().anyMatch(source -> source.inFoundersTeam(server, founder.get().player(), founderName, player));
    }

    /**
     * Like {@link #mayManage}, and tells a stranger why nothing happens: an action bar message that names the founder. A player
     * without a connection (a fake player) is a member anyway, so nobody is left to tell.
     *
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @param player     the player who wants to change it
     * @return whether the player may; when not, a player of a connection has been told
     */
    public static boolean mayManageOrTell(ServerLevel level, Settlement settlement, Player player) {
        if (mayManage(level, settlement, player)) {
            return true;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            tellRefused(level, settlement, serverPlayer);
        }
        return false;
    }

    /**
     * Tells a player that the settlement's founder manages it, with the action bar message every refusal uses.
     *
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @param player     the player who was refused
     */
    public static void tellRefused(ServerLevel level, Settlement settlement, ServerPlayer player) {
        player.sendOverlayMessage(Component.translatable(REFUSED_KEY, founderName(level, settlement).orElse("?"))
                .withStyle(ChatFormatting.RED));
    }

    /**
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @return the founder's current name, empty for a settlement without a founder
     */
    public static Optional<String> founderName(ServerLevel level, Settlement settlement) {
        return settlement.origins().founder().map(founder -> currentName(level.getServer(), founder));
    }

    /**
     * Makes a player the founder of a settlement: the founder record is rewritten, nothing else is saved. The settlers' own origin
     * records keep their old rescuer.
     *
     * @param level      the dimension of the settlement
     * @param settlement the settlement
     * @param id         the new founder's id
     * @param name       the new founder's name
     */
    public static void appoint(ServerLevel level, Settlement settlement, UUID id, String name) {
        SettlementData.get(level).updateOrigins(settlement, origins -> origins.withFounder(new Rescuer(id, name, DayClock.day(level))));
    }

    /** The name of the founder's id as the server knows it now: online, else in the name cache, else as stored. */
    private static String currentName(MinecraftServer server, Rescuer founder) {
        ServerPlayer online = server.getPlayerList().getPlayer(founder.player());
        if (online != null) {
            return online.getGameProfile().name();
        }
        return server.services().nameToIdCache().get(founder.player()).map(known -> known.name()).orElse(founder.name());
    }
}
