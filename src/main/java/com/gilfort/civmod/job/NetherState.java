package com.gilfort.civmod.job;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/**
 * What a Netherminer's trips leave to save with the settler (vault {@code Jobs/Netherminer.md}). Where it vanished is the
 * position of the settler itself, what it found is its job buffer.
 *
 * @param trip         the trip under way, empty at home
 * @param departureDay the day it left last, {@code -1} before the first trip
 * @param ward         what the potion drunk last still holds off
 */
public record NetherState(Optional<Trip> trip, long departureDay, Optional<FireWard> ward) {

    /** Save codec. */
    public static final Codec<NetherState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Trip.CODEC.optionalFieldOf("trip").forGetter(NetherState::trip),
            Codec.LONG.optionalFieldOf("departure_day", -1L).forGetter(NetherState::departureDay),
            FireWard.CODEC.optionalFieldOf("ward").forGetter(NetherState::ward)
    ).apply(instance, NetherState::new));

    /**
     * The trip under way.
     *
     * @param jobBlock    the JobBlock of the job
     * @param portal      the portal block it went through
     * @param day         the day it left
     * @param workedUntil the game time worked up to
     * @param awayTicks   the ticks spent behind the portal until then: each full hour of them risks an injury
     */
    public record Trip(BlockPos jobBlock, BlockPos portal, long day, long workedUntil, long awayTicks) {

        /** Save codec. */
        public static final Codec<Trip> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("job_block").forGetter(Trip::jobBlock),
                BlockPos.CODEC.fieldOf("portal").forGetter(Trip::portal),
                Codec.LONG.fieldOf("day").forGetter(Trip::day),
                Codec.LONG.fieldOf("worked_until").forGetter(Trip::workedUntil),
                Codec.LONG.validate(ticks -> ticks >= 0 ? DataResult.success(ticks) : DataResult.error(() -> "away_ticks " + ticks + " is negative"))
                        .fieldOf("away_ticks").forGetter(Trip::awayTicks)
        ).apply(instance, Trip::new));
    }
}
