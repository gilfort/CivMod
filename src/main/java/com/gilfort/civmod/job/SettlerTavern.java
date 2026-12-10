package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.entertainment.TavernSeats;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerDay;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * The Tavern evening of one settler (vault {@code Systems/Entertainment.md}, {@code Systems/Sitting.md}): books a seat at
 * the nearest Pantry whose Tavern Host is on shift, walks to it and sits down. Like {@link SettlerRest} it only says what
 * it wants as a {@link BodyStep}; the Settler Shell walks the settler and changes its activity.
 * <p>
 * The booking is the seat's reservation: it lasts for one evening, belongs to this settler alone and is checked against
 * the other settlers' bookings, so a seat is never shared. Nothing is saved: after a reload the settler books again at its
 * next decision. Nobody rides the seat; the settler sits in the pose of {@link Settler#sitDown}.
 * <p>
 * A guest that sits may fetch drinks at the counter of its Pantry and sip them at its seat ({@link SettlerDrinks}); this class
 * sends it to the counter and back.
 */
final class SettlerTavern {

    private static final double REACH = 2.0;
    /** Ticks a guest sits before its record bubble may show at the earliest (10 seconds). */
    private static final int RECORD_DELAY_MIN = 200;
    /** The random part of that delay in ticks, so the bubble shows 10 to 60 seconds after sitting down. */
    private static final int RECORD_DELAY_SPAN = 1000;
    /** Tells the record delay apart from other values picked from the same settler and day (the ASCII letters of "record"). */
    private static final long RECORD_SALT = 0x7265636F72640L;

    /** A seat booked for an evening. */
    private record Booking(String seat, BlockPos pantry, long day) {
    }

    /** The evening a guest was first seen sitting, and when. */
    private record Sitting(long day, long since) {
    }

    private final Settler settler;
    private final SettlerDrinks drinks;
    private @Nullable Booking booking;
    /** The evening on which the settler lost its seat (taken, removed, host gone) and goes home instead. */
    private long lostDay = Long.MIN_VALUE;
    /** When the guest sat down this evening, as far as the Tavern count saw; not saved. */
    private @Nullable Sitting sitting;

    /**
     * @param shell  the work object of the settler
     * @param drinks the settler's drinks, which the shell also puts down and catches up
     */
    SettlerTavern(SettlerWork shell, SettlerDrinks drinks) {
        this.settler = shell.settler();
        this.drinks = drinks;
    }

    /**
     * @param day the day of an evening
     * @return the key of the seat this settler has booked that evening
     */
    Optional<String> bookedSeat(long day) {
        Booking current = booking;
        return current != null && current.day() == day ? Optional.of(current.seat()) : Optional.empty();
    }

    /**
     * @param pantry the Pantry
     * @param day    the day of an evening
     * @return whether this settler has booked a seat at that Pantry for that evening
     */
    boolean bookedAt(BlockPos pantry, long day) {
        Booking current = booking;
        return current != null && current.day() == day && current.pantry().equals(pantry);
    }

    /**
     * The Schedule's question: does this settler spend the evening in the Tavern? Yes if it holds a seat that is still
     * there and free of players; it keeps the seat until bedtime (the Schedule stops asking at night), also after the
     * Tavern Host's shift ended. Otherwise, in the Tavern evening and if its Entertainment is not full, it books the free
     * seat nearest to it at the nearest Pantry with a Tavern Host on shift. A settler that lost its seat goes home for the
     * rest of the evening.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time
     * @return whether the settler goes to the Tavern
     */
    boolean attends(ServerLevel level, long day, long dayTime) {
        if (lostDay == day || !Participation.TAVERN.includes(settler)) {
            return false;
        }
        Booking current = booking;
        if (current != null && current.day() == day) {
            if (heldSeat(level).isPresent()) {
                return true;
            }
            booking = null;
            drinks.drop();
            lostDay = day;
            return false;
        }
        booking = null;
        if (!Tavern.isEvening(dayTime) || settler.getWork().entertainment().value() >= EntertainmentRules.MAX) {
            return false;
        }
        return SettlementData.get(level).settlement(settler.getSettlementId())
                .map(settlement -> book(level, settlement, EntertainmentRules.get(), day, dayTime)).orElse(false);
    }

    /** Books the free seat nearest to the settler at the nearest Pantry with a Tavern Host on shift and a free seat. */
    private boolean book(ServerLevel level, Settlement settlement, EntertainmentRules rules, long day, long dayTime) {
        Set<String> booked = null;
        for (SettlementBlock pantry : settlement.blocks().stream().filter(ClerkStorage::isPantry)
                .sorted(Comparator.comparingDouble((SettlementBlock block) -> block.pos().distSqr(settler.blockPosition()))).toList()) {
            if (!level.isLoaded(pantry.pos()) || !ClerkStorage.working(pantry, day, dayTime)) {
                continue;
            }
            if (booked == null) {
                booked = bookedByOthers(level, settlement, day);
            }
            Set<String> taken = booked;
            Optional<TavernSeats.Seat> seat = TavernSeats.around(level, pantry.pos(), rules.tavernRadius()).stream()
                    .filter(found -> !taken.contains(found.key()) && !TavernSeats.occupied(level, found))
                    .min(Comparator.comparingDouble((TavernSeats.Seat found) -> found.position().distanceToSqr(settler.position())));
            if (seat.isPresent()) {
                booking = new Booking(seat.get().key(), pantry.pos(), day);
                return true;
            }
        }
        return false;
    }

    /** The seats the other loaded settlers of the settlement have booked for the evening. */
    private Set<String> bookedByOthers(ServerLevel level, Settlement settlement, long day) {
        Set<String> seats = new HashSet<>();
        for (UUID member : settlement.members()) {
            Entity entity = level.getEntity(member);
            if (entity instanceof Settler other && other != settler) {
                other.getWork().tavernSeat(day).ifPresent(seats::add);
                // Class and Tavern evening overlap: a school seat is booked until the child's work day is over.
                other.getWork().schoolSeat(day).ifPresent(seats::add);
            }
        }
        return seats;
    }

    /** The booked seat as it is now, empty if there is no booking, the seat is gone or somebody rides it. */
    private Optional<TavernSeats.Seat> heldSeat(ServerLevel level) {
        Booking current = booking;
        if (current == null) {
            return Optional.empty();
        }
        return TavernSeats.find(level, current.pantry(), EntertainmentRules.get().tavernRadius(), current.seat())
                .filter(found -> !TavernSeats.occupied(level, found));
    }

    /** Gives up the booked seat, so another guest may book it (the settler leaves for its evening appointment). */
    void leave() {
        booking = null;
        sitting = null;
        drinks.drop();
    }

    /**
     * @param activity the settler's activity
     * @return the drink the settler carries to its seat or sips at it, empty if it holds none or is not in the Tavern
     */
    ItemStack drinkInHand(Activity activity) {
        return activity == Activity.TAVERN || activity == Activity.ORDER_DRINK ? drinks.inHand() : ItemStack.EMPTY;
    }

    /**
     * Walks to the booked seat; once the settler sits there it stays, or fetches a drink at the counter and comes back.
     *
     * @param level the level
     * @return walk to the counter or to the seat, stay when seated, or stand still if the seat is gone
     */
    BodyStep evening(ServerLevel level) {
        Optional<TavernSeats.Seat> seat = heldSeat(level);
        Booking current = booking;
        if (seat.isEmpty() || current == null) {
            drinks.drop();
            return BodyStep.STOP;
        }
        Optional<SettlerDrinks.Trip> toCounter = drinks.order(level, current.pantry());
        return toCounter.isPresent() ? new BodyStep.Walk(Activity.ORDER_DRINK, toCounter.get().target(), toCounter.get().reach()) : toSeat(seat.get());
    }

    private BodyStep toSeat(TavernSeats.Seat seat) {
        return settler.isSitting() ? BodyStep.STAY : new BodyStep.Walk(Activity.TAVERN, seat.walkTo(), REACH);
    }

    /**
     * The settler stands at the counter to fetch a drink: it waits for its turn, takes the drink and walks back to its seat.
     *
     * @param level the level
     * @return stay while waiting, else the way back to the seat
     */
    BodyStep atCounter(ServerLevel level) {
        if (drinks.atCounter(level) == SettlerDrinks.Counter.WAIT) {
            return BodyStep.STAY;
        }
        return heldSeat(level).map(this::toSeat).orElse(BodyStep.STOP);
    }

    /**
     * The settler reached its seat: it sits down there, facing the way of the seat.
     *
     * @param level the level
     * @return stay (sitting), or stand still if the seat is gone
     */
    BodyStep arrived(ServerLevel level) {
        Optional<TavernSeats.Seat> seat = heldSeat(level);
        if (seat.isEmpty()) {
            return BodyStep.STOP;
        }
        if (!settler.isSitting()) {
            settler.sitDown(seat.get().position(), seat.get().facing());
        }
        drinks.sip(level);
        return BodyStep.STAY;
    }

    /**
     * The record bubble (vault {@code Systems/Thought Bubbles.md}): a guest who sits at its seat shows it once an evening, a
     * random time after it was first seen sitting. The time is picked from the settler and the day, so it is the same on
     * every look and nothing is saved; the evening's mark is the Entertainment's {@code recordDay}.
     *
     * @param pantry   the Pantry that counts: only the guests of this Pantry are asked
     * @param day      the day of the evening
     * @param gameTime the game time
     * @return whether the settler is a guest of that Pantry whose record bubble is due and not yet settled
     */
    boolean recordDue(BlockPos pantry, long day, long gameTime) {
        Booking current = booking;
        boolean booked = current != null && current.day() == day;
        if (booked && !current.pantry().equals(pantry)) {
            return false;
        }
        if (!booked || !settler.isSitting() || settler.getWork().entertainment().recordSettled(day)) {
            sitting = null;
            return false;
        }
        Sitting seated = sitting;
        if (seated == null || seated.day() != day) {
            sitting = new Sitting(day, gameTime);
            return false;
        }
        return gameTime - seated.since() >= RECORD_DELAY_MIN + SettlerDay.pick(settler.getUUID(), day, RECORD_SALT, RECORD_DELAY_SPAN);
    }

    /**
     * @param activity the settler's activity
     * @return whether the settler sits at its seat: the pose is kept, the work break rule does not stand it up
     */
    boolean sitsAtSeat(Activity activity) {
        return activity == Activity.TAVERN && settler.isSitting();
    }
}
