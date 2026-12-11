package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.Chronicle;
import com.gilfort.civmod.chronicle.DiaryEntry;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;

/**
 * What the read-only grave screen shows (vault {@code Jobs/Undertaker.md}), sent from the server to the player who right clicks a
 * Gravestone: who lies there, the day and the cause of the death and the diary the settler kept. The death line belongs to the grave
 * and is no entry of the diary. Once the window is over the screen shows a memorial: the same data, no days left.
 *
 * @param name                the name of the settler
 * @param deathSettlementDay  the day of the death as the diary numbers it, counted from the founding; empty for a settler that was
 *                            never in a settlement or was saved before days were counted this way
 * @param cause               how it died; empty when it is not known
 * @param daysLeft            the days the window still runs, 0 for a memorial
 * @param diary               the diary of the settler, oldest entry first
 */
public record GraveReading(Component name, Optional<Long> deathSettlementDay, Optional<Component> cause, int daysLeft,
        List<DiaryEntry> diary)
        implements CustomPacketPayload {

    /** Payload type. */
    public static final Type<GraveReading> TYPE = new Type<>(CivMod.id("grave_reading"));

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, GraveReading> STREAM_CODEC = StreamCodec.composite(
            ComponentSerialization.STREAM_CODEC, GraveReading::name,
            ByteBufCodecs.optional(ByteBufCodecs.VAR_LONG), GraveReading::deathSettlementDay,
            ByteBufCodecs.optional(ComponentSerialization.STREAM_CODEC), GraveReading::cause,
            ByteBufCodecs.VAR_INT, GraveReading::daysLeft,
            DiaryEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), GraveReading::diary,
            GraveReading::new);

    /**
     * @param name               the name of the settler
     * @param deathSettlementDay the day of the death, counted from the founding
     * @param cause              how it died; empty when it is not known
     * @param daysLeft           the days the window still runs
     * @param diary              the diary of the settler
     */
    public GraveReading {
        diary = List.copyOf(diary);
    }

    /**
     * @param level the level
     * @param dead  the settler a Gravestone holds
     * @return what the screen of its grave shows today
     */
    public static GraveReading of(ServerLevel level, FallenSettler dead) {
        Chronicle chronicle = dead.chronicle(level);
        return new GraveReading(dead.name(level), chronicle.settlementDay(dead.deathDay()), dead.cause(),
                Graves.daysLeft(level, dead.deathDay()), chronicle.entries());
    }

    /**
     * @param kept what a Gravestone keeps of a settler whose window is over
     * @return what the screen of its memorial shows: no days left
     */
    public static GraveReading of(Memorial kept) {
        return new GraveReading(kept.name(), kept.deathSettlementDay(), kept.cause(), 0, kept.diary());
    }

    /**
     * @return whether the window is over, so nobody can revive the settler
     */
    public boolean memorial() {
        return daysLeft == 0;
    }

    @Override
    public Type<GraveReading> type() {
        return TYPE;
    }
}
