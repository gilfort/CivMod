package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.SettlementEntry;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The Chronicle tab of the Administrator window: the client asks for the Settlement Chronicle in pages of {@value #PAGE_SIZE}
 * lines, newest first. The server pages through the chronicle as it was when the newest page was asked for, so a line written in
 * the meantime neither repeats nor hides one; it shows the next time the window is opened.
 */
public final class ChronicleTabData {

    /** The number of lines of one page. */
    public static final int PAGE_SIZE = 20;
    /** The page that starts at the newest line. */
    public static final int NEWEST = -1;

    /** Server: the chronicle the pages are cut from, oldest first. */
    private List<SettlementEntry> snapshot = List.of();
    /** Client: the lines received, newest first. */
    private final List<SettlementEntry> lines = new ArrayList<>();
    private int older;
    private boolean loaded;

    /**
     * @return client: the lines received, newest first
     */
    public List<SettlementEntry> lines() {
        return Collections.unmodifiableList(lines);
    }

    /**
     * @return client: what to ask the next older page with, 0 once the first line of the chronicle is here
     */
    public int older() {
        return older;
    }

    /**
     * @return client: whether the newest page has arrived
     */
    public boolean loaded() {
        return loaded;
    }

    /** Server: cuts a page; {@code before} is what the client sent, so any number must do. */
    Page page(int containerId, List<SettlementEntry> chronicle, int before) {
        if (before < 0) {
            snapshot = chronicle;
        }
        int end = before < 0 ? snapshot.size() : Math.min(before, snapshot.size());
        int start = Math.max(0, end - PAGE_SIZE);
        return new Page(containerId, Math.max(NEWEST, before), snapshot.subList(start, end).reversed(), start);
    }

    /** Client: takes a page that continues what is here. */
    private boolean accept(Page page) {
        if (page.before() == NEWEST) {
            lines.clear();
        } else if (page.before() != older) {
            return false;
        }
        lines.addAll(page.entries());
        older = page.older();
        loaded = true;
        return true;
    }

    /**
     * Client → server: asks for a page.
     *
     * @param containerId the window's container id
     * @param before      {@link ChronicleTabData#NEWEST}, or {@link Page#older()} of the page before
     */
    public record Request(int containerId, int before) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Request> TYPE = new Type<>(CivMod.id("administrator_chronicle_request"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::containerId,
                ByteBufCodecs.VAR_INT, Request::before,
                Request::new);

        @Override
        public Type<Request> type() {
            return TYPE;
        }

        /**
         * Sends the page to the player's open Administrator window.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof AdministratorMenu menu && menu.containerId == containerId) {
                menu.chroniclePage(player, before).ifPresent(page -> PacketDistributor.sendToPlayer(player, page));
            }
        }
    }

    /**
     * Server → client: a page of the chronicle.
     *
     * @param containerId the window's container id
     * @param before      the {@link Request#before()} it answers
     * @param entries     at most {@value ChronicleTabData#PAGE_SIZE} lines, newest first
     * @param older       what to ask the next older page with, 0 if there is none
     */
    public record Page(int containerId, int before, List<SettlementEntry> entries, int older) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Page> TYPE = new Type<>(CivMod.id("administrator_chronicle_page"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Page::containerId,
                ByteBufCodecs.VAR_INT, Page::before,
                SettlementEntry.STREAM_CODEC.apply(ByteBufCodecs.list(PAGE_SIZE)), Page::entries,
                ByteBufCodecs.VAR_INT, Page::older,
                Page::new);

        /**
         * @param containerId the window's container id
         * @param before      the request it answers
         * @param entries     the lines, newest first
         * @param older       what to ask the next older page with
         */
        public Page {
            entries = List.copyOf(entries);
        }

        @Override
        public Type<Page> type() {
            return TYPE;
        }

        /**
         * Client: adds the lines to the open Administrator window.
         *
         * @param menu the open window
         * @return whether the page was for that window and continues what it shows
         */
        public boolean applyTo(AdministratorMenu menu) {
            return menu.containerId == containerId && menu.chronicle().accept(this);
        }
    }
}
