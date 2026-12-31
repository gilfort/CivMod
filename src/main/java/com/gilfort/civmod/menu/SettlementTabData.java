package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.AdministratorBonus;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobWeeks;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementNaming;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * The Settlement tab of the Administrator window: the numbers of the settlement, its name and colour, the good and bad weeks that
 * run, and "Try again" for every waiting settler. The client asks for the numbers when the tab is shown; each action of the tab is answered with the numbers and
 * the name and colour as the server holds them, so the window shows what was kept, also when the server refused a value.
 */
public final class SettlementTabData {

    /** {@link Report#retried()} of an answer that was not caused by a click on "Try again". */
    public static final int NOT_ASKED = -1;

    /** Client: the answer shown, null until one arrived. */
    private @Nullable Report shown;

    /**
     * @return client: the answer as it arrived last, empty before the first one
     */
    public Optional<Report> shown() {
        return Optional.ofNullable(shown);
    }

    /**
     * Server: the numbers and the identity of a settlement.
     *
     * @param containerId the window's container id
     * @param level       the settlement's dimension
     * @param settlement  the settlement
     * @param retried     {@link #NOT_ASKED}, or how many settlers a click on "Try again" reached
     * @return the report
     */
    static Report report(int containerId, ServerLevel level, Settlement settlement, int retried) {
        SettlementData data = SettlementData.get(level);
        return new Report(containerId, settlement.name().orElse(""), settlement.color(), settlement.members().size(),
                children(data, settlement), entries(settlement, ModSettlementEntryTypes.BIRTH.getId()),
                entries(settlement, ModSettlementEntryTypes.DEATH.getId()), weeks(level, data, settlement), retried,
                AdministratorBonus.percentOf(settlement));
    }

    private static List<Week> weeks(ServerLevel level, SettlementData data, Settlement settlement) {
        long today = DayClock.day(level);
        return JobWeeks.running(data, settlement, today, level.getRandom()).stream()
                .map(week -> new Week(week.job(), week.good(), (int) week.daysLeft(today)))
                .toList();
    }

    private static int children(SettlementData data, Settlement settlement) {
        return (int) settlement.members().stream().filter(member -> data.births().isChild(member)).count();
    }

    private static int entries(Settlement settlement, Identifier type) {
        return (int) settlement.chronicle().stream().filter(entry -> entry.type().equals(type)).count();
    }

    /**
     * Client → server: asks for the numbers.
     *
     * @param containerId the window's container id
     */
    public record Request(int containerId) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Request> TYPE = new Type<>(CivMod.id("administrator_settlement_request"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::containerId,
                Request::new);

        @Override
        public Type<Request> type() {
            return TYPE;
        }

        /**
         * Sends the numbers to the player's open Administrator window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            AdministratorMenu.answer(player, containerId, menu -> menu.settlementReport(player));
        }
    }

    /**
     * Client → server: the player typed a new name.
     *
     * @param containerId the window's container id
     * @param name        the name as typed; the server cleans it and refuses what is not 1 to
     *                    {@value SettlementNaming#MAX_LENGTH} characters
     */
    public record Rename(int containerId, String name) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Rename> TYPE = new Type<>(CivMod.id("administrator_settlement_rename"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Rename::containerId,
                ByteBufCodecs.stringUtf8(SettlementNaming.MAX_LENGTH), Rename::name,
                Rename::new);

        @Override
        public Type<Rename> type() {
            return TYPE;
        }

        /**
         * Renames the settlement of the player's open Administrator window and answers with the name it now has.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            AdministratorMenu.answer(player, containerId, menu -> menu.rename(player, name));
        }
    }

    /**
     * Client → server: the player chose a colour.
     *
     * @param containerId the window's container id
     * @param color       the colour as RGB; the server refuses what is not one of
     *                    {@link com.gilfort.civmod.settlement.SettlementColors#selectable()}
     */
    public record Recolor(int containerId, int color) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Recolor> TYPE = new Type<>(CivMod.id("administrator_settlement_recolor"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Recolor> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Recolor::containerId,
                ByteBufCodecs.INT, Recolor::color,
                Recolor::new);

        @Override
        public Type<Recolor> type() {
            return TYPE;
        }

        /**
         * Recolours the settlement of the player's open Administrator window and answers with the colour it now has.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            AdministratorMenu.answer(player, containerId, menu -> menu.recolor(player, color));
        }
    }

    /**
     * Client → server: the player pressed "Try again".
     *
     * @param containerId the window's container id
     */
    public record TryAgain(int containerId) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<TryAgain> TYPE = new Type<>(CivMod.id("administrator_settlement_try_again"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, TryAgain> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, TryAgain::containerId,
                TryAgain::new);

        @Override
        public Type<TryAgain> type() {
            return TYPE;
        }

        /**
         * Makes every waiting settler of the settlement check again and answers with how many there were.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            AdministratorMenu.answer(player, containerId, menu -> menu.tryAgainAll(player));
        }
    }

    /**
     * A week that runs today.
     *
     * @param job      the id of the Job
     * @param good     whether it is a good week
     * @param daysLeft the days it still runs, today included
     */
    public record Week(Identifier job, boolean good, int daysLeft) {

        private static final StreamCodec<RegistryFriendlyByteBuf, Week> STREAM_CODEC = StreamCodec.composite(
                Identifier.STREAM_CODEC, Week::job,
                ByteBufCodecs.BOOL, Week::good,
                ByteBufCodecs.VAR_INT, Week::daysLeft,
                Week::new);
    }

    /**
     * Server → client: the Settlement tab.
     *
     * @param containerId the window's container id
     * @param name        the settlement name, empty until the settlers choose one
     * @param color       the settlement colour as RGB
     * @param settlers    the settlers living there today, children included
     * @param children    how many of them are children
     * @param births      the births in the chronicle
     * @param deaths      the deaths in the chronicle
     * @param weeks       the weeks that run today, in the order of their Job ids
     * @param retried     {@link #NOT_ASKED}, or how many settlers a click on "Try again" reached
     * @param bonus       the work EXP the Administrator adds during its shift, in percent
     */
    public record Report(int containerId, String name, int color, int settlers, int children, int births, int deaths, List<Week> weeks,
            int retried, int bonus)
            implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Report> TYPE = new Type<>(CivMod.id("administrator_settlement"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Report> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Report::containerId,
                ByteBufCodecs.stringUtf8(SettlementNaming.MAX_LENGTH), Report::name,
                ByteBufCodecs.INT, Report::color,
                ByteBufCodecs.VAR_INT, Report::settlers,
                ByteBufCodecs.VAR_INT, Report::children,
                ByteBufCodecs.VAR_INT, Report::births,
                ByteBufCodecs.VAR_INT, Report::deaths,
                Week.STREAM_CODEC.apply(ByteBufCodecs.list()), Report::weeks,
                ByteBufCodecs.VAR_INT, Report::retried,
                ByteBufCodecs.VAR_INT, Report::bonus,
                Report::new);

        @Override
        public Type<Report> type() {
            return TYPE;
        }

        /**
         * Client: shows the numbers in the open Administrator window.
         *
         * @param menu the open window
         * @return whether it was for that window
         */
        public boolean applyTo(AdministratorMenu menu) {
            if (menu.containerId != containerId) {
                return false;
            }
            menu.settlementTab().shown = this;
            return true;
        }
    }
}
