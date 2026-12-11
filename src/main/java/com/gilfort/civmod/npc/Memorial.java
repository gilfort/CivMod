package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.chronicle.Chronicle;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.settlement.DayClock;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;

/**
 * What a Gravestone keeps of its settler once the window of the grave is over (vault {@code Jobs/Undertaker.md}): the name, the day
 * and the cause of the death and the diary. The settler itself, with its skills, jobs, looks and the rest of its saved data, is gone
 * for good, and nobody can revive it any more.
 *
 * @param name        the name of the settler
 * @param deathDay    the day of the death ({@code DayClock}, counted from 0)
 * @param foundingDay the founding day the settler's diary counted from; empty when it counted from none
 * @param cause       how it died; empty when it is not known
 * @param diary       the diary of the settler, oldest entry first
 */
public record Memorial(Component name, long deathDay, Optional<Long> foundingDay, Optional<Component> cause, List<DiaryEntry> diary) {

    /** Save codec. */
    public static final Codec<Memorial> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ComponentSerialization.CODEC.fieldOf("name").forGetter(Memorial::name),
            Codec.LONG.fieldOf("death_day").forGetter(Memorial::deathDay),
            Codec.LONG.optionalFieldOf("founding_day").forGetter(Memorial::foundingDay),
            ComponentSerialization.CODEC.optionalFieldOf("cause").forGetter(Memorial::cause),
            DiaryEntry.CODEC.listOf().optionalFieldOf("diary", List.of()).forGetter(Memorial::diary)
    ).apply(instance, Memorial::new));

    /**
     * @param name        the name of the settler
     * @param deathDay    the day of the death
     * @param foundingDay the founding day the diary counted from
     * @param cause       how it died; empty when it is not known
     * @param diary       the diary of the settler
     */
    public Memorial {
        diary = List.copyOf(diary);
    }

    /**
     * @param level the level
     * @param dead  the settler a grave held
     * @return what is left of it in the memorial
     */
    static Memorial of(ServerLevel level, FallenSettler dead) {
        Chronicle chronicle = dead.chronicle(level);
        return new Memorial(dead.name(level), dead.deathDay(), chronicle.foundingDay(), dead.cause(), chronicle.entries());
    }

    /**
     * @return the day of the death as the diary numbers it; empty when the diary counted from no settlement
     */
    Optional<Long> deathSettlementDay() {
        return foundingDay.map(founding -> DayClock.settlementDay(founding, deathDay));
    }
}
