package com.gilfort.civmod.menu;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.ClerkUpgrades;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementBlock;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The recipe tab of a Clerk's settler window (vault {@code Jobs/Clerk.md}, recipe tab): every producing JobBlock of the
 * settlement, at any distance. The tab exists while the Clerk JobBlock has the Recipe Upgrade; choosing a block opens its
 * Patterns window ({@link RemotePatterns}).
 * <p>
 * One instance per settler window on each side. The server reads the upgrade once per {@value #SYNC_INTERVAL} ticks, the
 * list only while the tab is open, and sends only what changed.
 */
public final class RecipeTerminal {

    /** Ticks between two reads while the window is open. */
    public static final int SYNC_INTERVAL = 20;

    /**
     * One producing JobBlock of the list.
     *
     * @param pos    its position
     * @param job    its Job
     * @param level  its level
     * @param loaded whether its chunk is loaded; only then can it be opened
     */
    public record Row(BlockPos pos, Job job, int level, boolean loaded) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, Row::pos,
                Job.STREAM_CODEC, Row::job,
                ByteBufCodecs.VAR_INT, Row::level,
                ByteBufCodecs.BOOL, Row::loaded,
                Row::new);
    }

    /**
     * What the tab shows.
     *
     * @param available whether the tab exists: the Clerk JobBlock has the Recipe Upgrade
     * @param onShift   whether the Clerk is on shift: a block can be chosen
     * @param rows      the producing JobBlocks, empty while the tab is not open
     */
    public record State(boolean available, boolean onShift, List<Row> rows) {

        /** A window without the tab. */
        static final State NONE = new State(false, false, List.of());

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, State> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, State::available,
                ByteBufCodecs.BOOL, State::onShift,
                Row.STREAM_CODEC.apply(ByteBufCodecs.list()), State::rows,
                State::new);
    }

    /** Whether the recipe tab is the selected one. */
    public enum Tab {
        /** It is selected: the list of blocks is read. */
        OPEN,
        /** Another tab is selected. */
        CLOSED
    }

    /**
     * The open settler window as the recipe tab sees it.
     *
     * @param clerk       the JobBlock of the settler's first Clerk job
     * @param tab         whether the recipe tab is selected
     * @param containerId the window's container id
     */
    public record Window(Optional<BlockPos> clerk, Tab tab, int containerId) {
    }

    private State state = State.NONE;
    private boolean wasActive;
    private int syncIn;

    /**
     * @return whether the window has the tab
     */
    public boolean available() {
        return state.available();
    }

    /**
     * @return what the tab shows
     */
    public State state() {
        return state;
    }

    /** Server, every tick of the open window. */
    void tick(ServerPlayer player, ServerLevel level, Window window, long dayTime) {
        update(level, window, dayTime).ifPresent(sync -> PacketDistributor.sendToPlayer(player, sync));
    }

    /**
     * Server: works out what to send now; reads at once when the tab opens.
     *
     * @param level   the level
     * @param window  the open settler window
     * @param dayTime the day time
     * @return what to send, empty if nothing is due or nothing changed
     */
    public Optional<Sync> update(ServerLevel level, Window window, long dayTime) {
        boolean tabActive = window.tab() == Tab.OPEN;
        if (tabActive && !wasActive) {
            syncIn = 0;
        }
        wasActive = tabActive;
        if (--syncIn > 0) {
            return Optional.empty();
        }
        syncIn = SYNC_INTERVAL;
        State now = window.clerk().filter(pos -> ClerkUpgrades.blockWith(level, pos, ClerkUpgrade.RECIPE).isPresent())
                .map(pos -> read(level, pos, window.tab(), dayTime)).orElse(State.NONE);
        if (now.equals(state)) {
            return Optional.empty();
        }
        state = now;
        return Optional.of(new Sync(window.containerId(), now));
    }

    private static State read(ServerLevel level, BlockPos clerk, Tab tab, long dayTime) {
        List<Row> rows = tab == Tab.OPEN
                ? producing(level, clerk).stream()
                        .map(block -> new Row(block.pos(), block.jobType(), block.level(), level.isLoaded(block.pos())))
                        .toList()
                : List.of();
        return new State(true, ClerkStorage.working(level, clerk, dayTime), rows);
    }

    /** The producing JobBlocks of the settlement of the Clerk JobBlock, by Job and then position. */
    static List<SettlementBlock> producing(ServerLevel level, BlockPos clerk) {
        return JobBlockSite.at(level, clerk)
                .map(site -> site.settlement().blocks().stream()
                        .filter(block -> block.jobType().category() == JobCategory.PRODUCING)
                        .sorted(Comparator.comparing((SettlementBlock block) -> block.jobType().displayName().getString())
                                .thenComparing(SettlementBlock::pos))
                        .toList())
                .orElse(List.of());
    }

    /**
     * Server → client: the recipe tab of the open settler window changed.
     *
     * @param containerId the settler window's container id
     * @param state       what the tab shows now
     */
    public record Sync(int containerId, State state) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Sync> TYPE = new Type<>(CivMod.id("recipe_terminal_sync"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::containerId,
                State.STREAM_CODEC, Sync::state,
                Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }

        /**
         * Client: applies the state to the open settler window.
         *
         * @param menu the open settler window
         * @return whether the tab came or went (the screen rebuilds then)
         */
        public boolean applyTo(SettlerMenu menu) {
            if (menu.containerId != containerId) {
                return false;
            }
            RecipeTerminal terminal = menu.recipes();
            boolean was = terminal.available();
            terminal.state = state;
            return was != terminal.available();
        }
    }

    /**
     * Client → server: a click on a block of the list.
     *
     * @param containerId the settler window's container id
     * @param pos         the block
     */
    public record Open(int containerId, BlockPos pos) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Open> TYPE = new Type<>(CivMod.id("recipe_terminal_open"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Open::containerId,
                BlockPos.STREAM_CODEC, Open::pos,
                Open::new);

        @Override
        public Type<Open> type() {
            return TYPE;
        }

        /**
         * Opens the block's Patterns window through the player's open settler window, if that is the window the click names.
         *
         * @param player the player
         */
        public void handle(ServerPlayer player) {
            if (player.containerMenu instanceof SettlerMenu menu && menu.containerId == containerId) {
                menu.openPatterns(player, pos);
            }
        }
    }
}
