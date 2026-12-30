package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.entertainment.TavernSeats;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerDues;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Education;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.TimeWindow;
import com.gilfort.civmod.settlement.Births;
import com.gilfort.civmod.settlement.Dues;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

/**
 * School for one settler (vault {@code Systems/Children.md}, {@code Jobs/Teacher.md}). In the school hours
 * ({@link ChildRules#schoolHours}) a child books a seat near a Teacher's Desk with a Teacher, walks there and sits down; at
 * every decision on that seat with the Teacher at work the time counts. At the end of school it gives the seat up. In the
 * evening the day counts if that was at least half of the school time and the child misses nothing.
 * A counted day gives the child its roll for a higher education level, and the Teacher is paid for it here too.
 * <p>
 * The booking is the seat's reservation for the school day. It is not saved: after a reload the child books again. With fewer
 * seats than children the oldest are served first: a child leaves one free seat for every older child that has none yet.
 */
public final class SettlerSchool {

    /** How far from the Teacher's Desk a seat may stand. */
    public static final int SEAT_RADIUS_BLOCKS = 8;
    private static final double REACH_BLOCKS = 2.0;

    /** A seat booked for a school day. */
    private record Booking(String seat, BlockPos desk, UUID teacher, long day) {
    }

    /** A desk with a Teacher and the seats around it that are still free. */
    private record Room(BlockPos desk, UUID teacher, List<TavernSeats.Seat> free, int places) {
    }

    private final SettlerWork shell;
    private final Settler settler;
    private @Nullable Booking booking;
    private SchoolRecord record = SchoolRecord.NONE;

    /**
     * @param shell the work object of the settler
     */
    SettlerSchool(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    SchoolRecord record() {
        return record;
    }

    void restore(SchoolRecord saved) {
        record = saved;
    }

    Optional<String> bookedSeat(long day) {
        return today(day).map(Booking::seat);
    }

    Optional<BlockPos> bookedDesk(long day) {
        return today(day).map(Booking::desk);
    }

    private Optional<Booking> today(long day) {
        return Optional.ofNullable(booking).filter(current -> current.day() == day);
    }

    /**
     * Whether the settler goes to class now: a child in the school hours that holds a seat of today, or can book one.
     *
     * @param level   the level
     * @param day     the day
     * @param dayTime the day time
     * @return whether it has a seat in class
     */
    boolean attends(ServerLevel level, long day, long dayTime) {
        if (!settler.isChild() || !ChildRules.get().schoolHours().covers(dayTime)) {
            return false;
        }
        Booking current = booking;
        if (current != null && current.day() == day && heldSeat(level).isPresent() && stillTaught(level, current)) {
            return true;
        }
        if (current != null) {
            // The seat or the Teacher is gone.
            leaveSeat();
        }
        return SettlementData.get(level).settlement(settler.getSettlementId()).map(settlement -> book(level, settlement, day)).orElse(false);
    }

    /** The way to the booked seat; once the child sits there it stays. */
    BodyStep lesson(ServerLevel level) {
        if (settler.isSitting()) {
            return BodyStep.STAY;
        }
        return heldSeat(level).<BodyStep>map(seat -> new BodyStep.Walk(Activity.SCHOOL, seat.walkTo(), REACH_BLOCKS)).orElse(BodyStep.STOP);
    }

    /** The child reached its seat: it sits down there, facing the way of the seat. */
    BodyStep arrived(ServerLevel level) {
        if (settler.isSitting()) {
            return BodyStep.STAY;
        }
        Optional<TavernSeats.Seat> seat = heldSeat(level);
        seat.ifPresent(found -> settler.sitDown(found.position(), found.facing()));
        return seat.isPresent() ? BodyStep.STAY : BodyStep.STOP;
    }

    /** Whether the child sits on its seat: the pose is kept, nobody starts a conversation with it. */
    boolean sitsAtSeat(Activity activity) {
        return activity == Activity.SCHOOL && settler.isSitting();
    }

    /**
     * The part of school in every decision: time in class is counted, at the end of school the seat is given up, and once the
     * child's work day is over the day is judged.
     *
     * @param level    the level
     * @param day      the day
     * @param dayTime  the day time
     * @param activity what the settler did since the last decision
     */
    void observe(ServerLevel level, long day, long dayTime, Activity activity) {
        Booking current = booking;
        if (!settler.isChild() || current == null && record.lesson().isEmpty()) {
            return;
        }
        if (dayTime >= shell.dayTimes(day).workEnd()) {
            booking = null;
            endDay(level, day, level.getRandom());
        } else if (current != null && !ChildRules.get().schoolHours().covers(dayTime)) {
            leaveSeat();
        } else if (current != null && current.day() == day && sitsAtSeat(activity)) {
            count(level, current);
        }
    }

    /**
     * Judges a school day, once.
     *
     * @param level  the level
     * @param day    the day
     * @param random the random source of what a counted day gives
     * @return whether it counts now; false for a day judged before
     */
    boolean endDay(ServerLevel level, long day, RandomSource random) {
        Optional<SchoolRecord.Lesson> open = record.lesson().filter(lesson -> lesson.day() == day && !lesson.closed());
        if (open.isEmpty()) {
            return false;
        }
        SchoolRecord.Lesson lesson = open.get();
        record = new SchoolRecord(Optional.of(lesson.close()), record.paidDay());
        TimeWindow school = ChildRules.get().schoolHours();
        boolean counts = settler.isChild() && 2L * lesson.ticks() >= school.end() - school.start() && !shell.missesNeed(level);
        if (counts) {
            counted(level, lesson, random);
        }
        return counts;
    }

    /** A counted school day: everything it gives happens here, with the Teacher, its level and the desk of the lesson. */
    private void counted(ServerLevel level, SchoolRecord.Lesson lesson, RandomSource random) {
        Education.schoolDay(settler, lesson.teacherLevel(), random);
        SettlementData data = SettlementData.get(level);
        // A Teacher that is not loaded takes the day once it is; one that gave up the desk is owed nothing, also if it is
        // now an apprentice there.
        if (JobBlockSite.blockAt(level, lesson.desk()).filter(block -> block.isAssignee(lesson.teacher())).isEmpty()) {
            return;
        }
        data.dues().addTaughtDay(lesson.teacher(), new Dues.TaughtDay(lesson.day(), lesson.desk()));
        if (level.getEntity(lesson.teacher()) instanceof Settler teacher) {
            SettlerDues.collect(level, teacher);
        }
    }

    /**
     * Pays this settler, a Teacher, for a school day with a counted child: once a day, however many children.
     *
     * @param level the level
     * @param desk  the Teacher's Desk
     * @param day   the school day
     */
    void pay(ServerLevel level, BlockPos desk, long day) {
        if (record.paidDay() == day) {
            return;
        }
        Optional<SettlerJob> job = settler.jobAt(desk).filter(held -> held.jobType() == ModJobs.TEACHER.get());
        Optional<JobBlockSite> site = JobBlockSite.at(level, desk);
        if (job.isPresent() && site.isPresent()) {
            shell.gainExp(level, job.get(), ChildRules.get().teacherExp() * site.get().level(), SettlementRules.skillCap(site.get().level()));
            record = new SchoolRecord(record.lesson(), day);
        }
    }

    private void leaveSeat() {
        booking = null;
        settler.standUp();
    }

    private void count(ServerLevel level, Booking current) {
        Optional<SchoolRecord.Lesson> today = record.lesson().filter(lesson -> lesson.day() == current.day());
        if (today.map(SchoolRecord.Lesson::closed).orElse(false)) {
            return;
        }
        if (!(level.getEntity(current.teacher()) instanceof Settler teacher)) {
            return;
        }
        teacher.getWork().teachingLevel(current.desk()).ifPresent(teacherLevel -> {
            int ticks = today.map(SchoolRecord.Lesson::ticks).orElse(0) + SettlerWork.DECISION_INTERVAL;
            record = new SchoolRecord(Optional.of(
                    new SchoolRecord.Lesson(current.day(), ticks, current.teacher(), current.desk(), teacherLevel, false)), record.paidDay());
        });
    }

    private Optional<TavernSeats.Seat> heldSeat(ServerLevel level) {
        Booking current = booking;
        if (current == null) {
            return Optional.empty();
        }
        return TavernSeats.find(level, current.desk(), SEAT_RADIUS_BLOCKS, current.seat()).filter(found -> !TavernSeats.occupied(level, found));
    }

    private static boolean stillTaught(ServerLevel level, Booking booking) {
        return JobBlockSite.blockAt(level, booking.desk()).flatMap(SettlerSchool::teacherOf).filter(booking.teacher()::equals).isPresent();
    }

    /** The settler that teaches at a JobBlock: none at another block, or at a desk that is not connected. */
    private static Optional<UUID> teacherOf(SettlementBlock block) {
        return block.connected() ? block.assignee(ModJobs.TEACHER.get()).map(SettlementBlock.Assignee::id) : Optional.empty();
    }

    /** Books the free seat nearest to the child at the nearest desk with a place left, unless older children need it. */
    private boolean book(ServerLevel level, Settlement settlement, long day) {
        List<SettlementBlock> desks = settlement.blocks().stream()
                .filter(block -> teacherOf(block).isPresent() && level.isLoaded(block.pos()))
                .sorted(Comparator.comparingDouble((SettlementBlock block) -> block.pos().distSqr(settler.blockPosition())))
                .toList();
        if (desks.isEmpty()) {
            return false;
        }
        Births births = SettlementData.get(level).births();
        Set<String> taken = MemberSeats.inClassOrTavern(level, settlement, settler, day);
        Map<BlockPos, Integer> pupils = new HashMap<>();
        int olderWaiting = 0;
        for (UUID member : settlement.members()) {
            if (member.equals(settler.getUUID()) || !(level.getEntity(member) instanceof Settler other)) {
                continue;
            }
            Optional<BlockPos> desk = other.getWork().school().bookedDesk(day);
            if (desk.isPresent()) {
                pupils.merge(desk.get(), 1, Integer::sum);
            } else if (other.isChild() && olderThanThis(births, member)) {
                olderWaiting++;
            }
        }
        for (UUID visitor : settlement.inn().visits().keySet()) {
            if (level.getEntity(visitor) instanceof Settler guest) {
                guest.visitorDay().heldSeat().ifPresent(taken::add);
            }
        }
        List<Room> rooms = rooms(level, desks, taken, pupils);
        if (rooms.stream().mapToInt(Room::places).sum() <= olderWaiting) {
            return false;
        }
        Room room = rooms.stream().filter(found -> found.places() > 0).findFirst().orElseThrow();
        TavernSeats.Seat seat = room.free().stream()
                .min(Comparator.comparingDouble(found -> found.position().distanceToSqr(settler.position()))).orElseThrow();
        booking = new Booking(seat.key(), room.desk(), room.teacher(), day);
        return true;
    }

    /** The places left at each desk: a seat in reach of two desks counts for the first only. */
    private static List<Room> rooms(ServerLevel level, List<SettlementBlock> desks, Set<String> taken, Map<BlockPos, Integer> pupils) {
        Set<String> seen = new HashSet<>(taken);
        List<Room> rooms = new ArrayList<>();
        for (SettlementBlock desk : desks) {
            List<TavernSeats.Seat> free = TavernSeats.around(level, desk.pos(), SEAT_RADIUS_BLOCKS).stream()
                    .filter(seat -> !TavernSeats.occupied(level, seat) && seen.add(seat.key()))
                    .toList();
            int open = ChildRules.get().seatsPerTeacher() - pupils.getOrDefault(desk.pos(), 0);
            rooms.add(new Room(desk.pos(), teacherOf(desk).orElseThrow(), free, Math.max(0, Math.min(free.size(), open))));
        }
        return rooms;
    }

    /** Older is closer to growing up; of two born the same day the UUID decides, so every child sees the same order. */
    private boolean olderThanThis(Births births, UUID other) {
        int mine = births.of(settler.getUUID()).orElseThrow().daysLeft();
        int theirs = births.of(other).orElseThrow().daysLeft();
        return theirs < mine || theirs == mine && other.compareTo(settler.getUUID()) < 0;
    }
}
