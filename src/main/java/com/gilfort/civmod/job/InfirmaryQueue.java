package com.gilfort.civmod.job;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/**
 * Who waits at an Infirmary (vault {@code Jobs/Doctor.md}): the patients standing there, in the order they arrived, and
 * which Doctor treats whom. One Doctor has one patient at a time.
 * <p>
 * The queue is loose and not saved, like the one at a Clerk's counter: a patient says every tick that it is there, a
 * Doctor says every tick whom it treats, and whoever stops saying so drops out after {@value #STALE_TICKS} ticks. A
 * removed Infirmary takes its queue with it ({@link #forget}).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class InfirmaryQueue {

    /** A patient or Doctor that has not been heard of for this many ticks is gone. */
    static final long STALE_TICKS = 40L;

    /** The patients of each Infirmary; the map keeps the order of arrival. */
    private static final Map<GlobalPos, Map<UUID, Place>> QUEUES = new HashMap<>();

    /** The place of one patient in a queue. */
    private static final class Place {

        /** Game time the patient last said it is there. */
        private long seen;
        /** The Doctor that treats it, null while it waits. */
        private @Nullable UUID doctor;
        /** Game time the Doctor last said it treats this patient. */
        private long treated;

        private boolean takenByAnother(UUID asking, long now) {
            return doctor != null && !doctor.equals(asking) && now - treated <= STALE_TICKS;
        }
    }

    private InfirmaryQueue() {
    }

    /**
     * The patient is at the Infirmary: it joins the end of the queue, or keeps its place in it.
     *
     * @param level     the level
     * @param infirmary the Infirmary
     * @param patient   the patient
     */
    static void arrive(ServerLevel level, BlockPos infirmary, UUID patient) {
        long now = level.getGameTime();
        Map<UUID, Place> queue = QUEUES.computeIfAbsent(key(level, infirmary), found -> new LinkedHashMap<>());
        queue.values().removeIf(place -> now - place.seen > STALE_TICKS);
        queue.computeIfAbsent(patient, found -> new Place()).seen = now;
    }

    /**
     * The patient gives up its place: it is full, was sent home or walks elsewhere.
     *
     * @param level     the level
     * @param infirmary the Infirmary
     * @param patient   the patient
     */
    static void leave(ServerLevel level, BlockPos infirmary, UUID patient) {
        GlobalPos key = key(level, infirmary);
        Map<UUID, Place> queue = QUEUES.get(key);
        if (queue != null) {
            queue.remove(patient);
            if (queue.isEmpty()) {
                QUEUES.remove(key);
            }
        }
    }

    /**
     * Whom a Doctor treats now; called every tick while it works at its Infirmary. It keeps the patient it has, else it
     * gets the one that waits longest among those it may treat and no other Doctor has.
     *
     * @param level     the level
     * @param infirmary the Infirmary
     * @param doctor    the Doctor
     * @param mayTreat  which patients this Doctor may take
     * @return the patient, empty if nobody waits for this Doctor
     */
    static Optional<UUID> take(ServerLevel level, BlockPos infirmary, UUID doctor, Predicate<UUID> mayTreat) {
        long now = level.getGameTime();
        Map<UUID, Place> queue = QUEUES.getOrDefault(key(level, infirmary), Map.of());
        Optional<Map.Entry<UUID, Place>> next = queue.entrySet().stream()
                .filter(entry -> now - entry.getValue().seen <= STALE_TICKS && doctor.equals(entry.getValue().doctor))
                .findFirst()
                .or(() -> queue.entrySet().stream()
                        .filter(entry -> now - entry.getValue().seen <= STALE_TICKS && !entry.getValue().takenByAnother(doctor, now)
                                && mayTreat.test(entry.getKey()))
                        .findFirst());
        next.ifPresent(entry -> {
            entry.getValue().doctor = doctor;
            entry.getValue().treated = now;
        });
        return next.map(Map.Entry::getKey);
    }

    /**
     * @param level     the level
     * @param infirmary the Infirmary
     * @param asking    a Doctor
     * @return who is there and no other Doctor has, in the order of arrival
     */
    static List<UUID> waiting(ServerLevel level, BlockPos infirmary, UUID asking) {
        long now = level.getGameTime();
        return QUEUES.getOrDefault(key(level, infirmary), Map.of()).entrySet().stream()
                .filter(entry -> now - entry.getValue().seen <= STALE_TICKS && !entry.getValue().takenByAnother(asking, now))
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * @param level     the level
     * @param infirmary the Infirmary
     * @param patient   a patient
     * @return whether a Doctor has it now
     */
    static boolean treated(ServerLevel level, BlockPos infirmary, UUID patient) {
        Place place = QUEUES.getOrDefault(key(level, infirmary), Map.of()).get(patient);
        return place != null && place.doctor != null && level.getGameTime() - place.treated <= STALE_TICKS;
    }

    /**
     * The JobBlock is removed: its queue goes.
     *
     * @param level    the level
     * @param jobBlock the JobBlock, an Infirmary or any other (which has no queue)
     */
    public static void forget(ServerLevel level, BlockPos jobBlock) {
        QUEUES.remove(key(level, jobBlock));
    }

    private static GlobalPos key(ServerLevel level, BlockPos infirmary) {
        return GlobalPos.of(level.dimension(), infirmary.immutable());
    }

    @SubscribeEvent
    static void onServerStopped(ServerStoppedEvent event) {
        QUEUES.clear();
    }
}
