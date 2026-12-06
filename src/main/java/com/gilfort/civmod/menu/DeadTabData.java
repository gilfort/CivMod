package com.gilfort.civmod.menu;

import java.util.Comparator;
import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.CorpseWindow;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobBlockSite;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;

/**
 * What the "Dead" tab of the Mortuary window shows (vault {@code Jobs/Undertaker.md}): the dead of the settlement whose
 * window still runs, the oldest death first. It reads the settlement's record of the dead, so it costs one pass over a short
 * list and loads no chunk. The server sends it while the window is open whenever it changed ({@link Sync}); it changes when
 * the record changes and once at every new day, when the days left fall.
 *
 * @param dead the rows, the oldest death first
 */
public record DeadTabData(List<Row> dead) {

    /** Nobody dead (any other JobBlock, or before the first sync). */
    public static final DeadTabData EMPTY = new DeadTabData(List.of());

    /**
     * One dead settler.
     *
     * @param name     the name the settler had
     * @param pos      where the corpse or the grave is; for a carried settler where it was picked up
     * @param state    whether it lies as a corpse, is carried or lies in a grave
     * @param daysLeft the days left of its window, at least 1 (the last day reads 1)
     */
    public record Row(Component name, BlockPos pos, DeadState state, int daysLeft) {

        private static final StreamCodec<ByteBuf, DeadState> STATE_CODEC = ByteBufCodecs.idMapper(i -> DeadState.values()[i],
                DeadState::ordinal);

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.STREAM_CODEC, Row::name,
                BlockPos.STREAM_CODEC, Row::pos,
                STATE_CODEC, Row::state,
                ByteBufCodecs.VAR_INT, Row::daysLeft,
                Row::new);
    }

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, DeadTabData> STREAM_CODEC = StreamCodec.composite(
            Row.STREAM_CODEC.apply(ByteBufCodecs.list()), DeadTabData::dead,
            DeadTabData::new);

    /**
     * @param dead the rows, the oldest death first
     */
    public DeadTabData {
        dead = List.copyOf(dead);
    }

    /**
     * Reads the tab of a Mortuary. The days left are the window of the corpse rules from the day of death, the same count as
     * the corpse's own name; the end day saved in an entry is only a snapshot.
     *
     * @param level the level
     * @param pos   the JobBlock position
     * @return the current tab ({@link #EMPTY} for any other JobBlock)
     */
    public static DeadTabData of(ServerLevel level, BlockPos pos) {
        // Absent when the JobBlock left its settlement since the menu opened.
        return JobBlockSite.at(level, pos).filter(site -> site.block().jobType() == ModJobs.UNDERTAKER.get()).map(site -> {
            long today = DayClock.day(level);
            int windowDays = CorpseRules.get().windowDays();
            // A stable sort: deaths of one day keep the order they were recorded in.
            List<Row> rows = site.settlement().dead().entries().stream().sorted(Comparator.comparingLong(DeadEntry::deathDay)).map(entry -> new Row(
                    entry.name(), entry.pos(), entry.state(), CorpseWindow.daysLeft(CorpseWindow.endDay(entry.deathDay(), windowDays), today)))
                    .filter(row -> row.daysLeft() > 0).toList();
            return new DeadTabData(rows);
        }).orElse(EMPTY);
    }

    /**
     * Server → client: the Dead tab of the open menu changed.
     *
     * @param containerId the menu's container id
     * @param tab         the tab
     */
    public record Sync(int containerId, DeadTabData tab) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Sync> TYPE = new Type<>(CivMod.id("dead_tab"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::containerId,
                DeadTabData.STREAM_CODEC, Sync::tab,
                Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
