package com.gilfort.civmod.job;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.server.level.ServerLevel;

/**
 * The seats the loaded members of a settlement have booked for a day (vault {@code Systems/Sitting.md}), as keys of
 * {@link com.gilfort.civmod.entertainment.TavernSeats}. Class and Tavern evening overlap: a school seat is booked until the
 * child's work day is over.
 */
public final class MemberSeats {

    private MemberSeats() {
    }

    /**
     * @param level      the level
     * @param settlement the settlement
     * @param asking     the settler that looks for a seat, whose own bookings do not count
     * @param day        the day
     * @return the booked seats in class
     */
    public static Set<String> inClass(ServerLevel level, Settlement settlement, Settler asking, long day) {
        return of(level, settlement, asking, work -> Stream.of(work.schoolSeat(day)));
    }

    /**
     * @param level      the level
     * @param settlement the settlement
     * @param asking     the settler that looks for a seat, whose own bookings do not count
     * @param day        the day
     * @return the booked seats in class and in the Tavern
     */
    static Set<String> inClassOrTavern(ServerLevel level, Settlement settlement, Settler asking, long day) {
        return of(level, settlement, asking, work -> Stream.of(work.schoolSeat(day), work.tavernSeat(day)));
    }

    private static Set<String> of(ServerLevel level, Settlement settlement, Settler asking,
            Function<SettlerWork, Stream<Optional<String>>> bookings) {
        Set<String> seats = new HashSet<>();
        for (UUID member : settlement.members()) {
            if (level.getEntity(member) instanceof Settler other && other != asking) {
                bookings.apply(other.getWork()).forEach(booked -> booked.ifPresent(seats::add));
            }
        }
        return seats;
    }
}
