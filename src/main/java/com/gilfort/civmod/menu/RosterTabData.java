package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.RosterEntry;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The Roster tab of the Administrator window: the client asks for the Roster when the tab is shown, and the server answers
 * with the settlers and the Jobs of the settlement.
 */
public final class RosterTabData {

    /** Client: the answer shown, null until one arrived. */
    private @Nullable Report shown;

    /**
     * @return client: the Roster as it arrived last, empty before the first answer
     */
    public Optional<Report> shown() {
        return Optional.ofNullable(shown);
    }

    /**
     * Client → server: asks for the Roster.
     *
     * @param containerId the window's container id
     */
    public record Request(int containerId) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Request> TYPE = new Type<>(CivMod.id("administrator_roster_request"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::containerId,
                Request::new);

        @Override
        public Type<Request> type() {
            return TYPE;
        }

        /**
         * Sends the Roster to the player's open Administrator window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof AdministratorMenu menu && menu.containerId == containerId) {
                menu.rosterReport(player).ifPresent(report -> PacketDistributor.sendToPlayer(player, report));
            }
        }
    }

    /**
     * Server → client: the Roster.
     *
     * @param containerId the window's container id
     * @param settlers    the settlers, in the order they joined
     * @param jobs        every Job with the places taken and offered
     */
    public record Report(int containerId, List<RosterEntry> settlers, List<JobPlaces.Line> jobs) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Report> TYPE = new Type<>(CivMod.id("administrator_roster"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Report> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Report::containerId,
                RosterEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), Report::settlers,
                JobPlaces.Line.STREAM_CODEC.apply(ByteBufCodecs.list()), Report::jobs,
                Report::new);

        /**
         * @param containerId the window's container id
         * @param settlers    the settlers
         * @param jobs        the Jobs
         */
        public Report {
            settlers = List.copyOf(settlers);
            jobs = List.copyOf(jobs);
        }

        @Override
        public Type<Report> type() {
            return TYPE;
        }

        /**
         * Client: shows the Roster in the open Administrator window.
         *
         * @param menu the open window
         * @return whether it was for that window
         */
        public boolean applyTo(AdministratorMenu menu) {
            if (menu.containerId != containerId) {
                return false;
            }
            menu.roster().shown = this;
            return true;
        }
    }
}
