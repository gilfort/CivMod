package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.logistics.DeliveryTask;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.Deliveries;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;

/**
 * A trip of a Deliveryman in catch-up, worked out but not arrived yet (vault {@code Jobs/Deliveryman.md}): a trip longer
 * than the time left of an hour carries over, and its items move when its time is paid off. Not saved: a run that ends
 * first moves nothing.
 *
 * @param tasks  the delivery tasks of the trip
 * @param target the store it starts from, where what is left of the load goes
 * @param ticks  the time still to walk
 */
record CatchUpTrip(List<UUID> tasks, BlockPos target, double ticks) {

    /** Walking speed of a settler for the trip estimate (about 4 blocks per second). */
    private static final double WALK_BLOCKS_PER_TICK = 0.2;
    /** Ticks a Deliveryman spends at each stop of a trip (estimate). */
    static final int STOP_TICKS = 40;

    /**
     * @param start     the store
     * @param stops     the places the trip calls at, in order
     * @param walkSpeed the walk speed factor of the biome at the JobBlock
     * @return the ticks of the trip: from the store along the stops and back, plus the time at each stop and the store
     */
    static double ticks(BlockPos start, List<BlockPos> stops, double walkSpeed) {
        double distance = 0.0;
        BlockPos at = start;
        for (BlockPos stop : stops) {
            distance += Math.sqrt(at.distSqr(stop));
            at = stop;
        }
        distance += Math.sqrt(at.distSqr(start));
        return distance / (WALK_BLOCKS_PER_TICK * walkSpeed) + STOP_TICKS * (stops.size() + 1);
    }

    /**
     * @param time the time walked without arriving
     * @return the trip with that much less to walk
     */
    CatchUpTrip walked(double time) {
        return new CatchUpTrip(tasks, target, ticks - time);
    }

    /** Locks the free tasks of the trip, so no other Deliveryman sets out for them; repeated each hour under way. */
    void lock(SettlementData data, Settlement settlement, Settler settler, long day) {
        for (UUID id : tasks) {
            Deliveries.get(settlement, id).filter(task -> task.takerOn(day).isEmpty()).ifPresent(
                    task -> Deliveries.take(data, settlement, id, settler.getUUID(), settler.getName().getString(), day));
        }
    }

    /** Frees the tasks of a trip that does not arrive any more. */
    void release(SettlementData data, Settlement settlement, UUID settler) {
        for (UUID id : tasks) {
            Deliveries.get(settlement, id).filter(task -> task.taker().filter(taker -> taker.settler().equals(settler)).isPresent())
                    .ifPresent(task -> Deliveries.release(data, settlement, id));
        }
    }

    /**
     * @return the task with that id on arrival, empty when it is gone or another Deliveryman has it
     */
    static Optional<DeliveryTask> arriving(Settlement settlement, UUID id, UUID settler, long day) {
        return Deliveries.get(settlement, id).filter(task -> task.takerOn(day).map(taker -> taker.settler().equals(settler)).orElse(true));
    }
}
