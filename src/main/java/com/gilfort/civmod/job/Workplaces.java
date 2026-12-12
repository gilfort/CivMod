package com.gilfort.civmod.job;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.BiomeBonus;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * The {@link Workplace}s of a settler, one per JobBlock it works for: what the shell keeps per job (buffer, status,
 * work place of the day, scan) and the queries the GUI reads from them.
 */
final class Workplaces {

    private final Settler settler;
    private final Map<BlockPos, Workplace> byJobBlock = new HashMap<>();

    Workplaces(Settler settler) {
        this.settler = settler;
    }

    /** @return the Workplace of that job (created if missing) */
    Workplace of(BlockPos jobBlock) {
        return byJobBlock.computeIfAbsent(jobBlock, Workplace::new);
    }

    /** @return the Workplace of that job, empty if it has none (for queries that must not create one) */
    Optional<Workplace> existing(BlockPos jobBlock) {
        return Optional.ofNullable(byJobBlock.get(jobBlock));
    }

    /** @return every Workplace of the settler */
    Collection<Workplace> all() {
        return byJobBlock.values();
    }

    /** @return the JobBlocks the settler has a Workplace for */
    List<BlockPos> blocks() {
        return List.copyOf(byJobBlock.keySet());
    }

    /** Removes the Workplace of a job; null if it had none. */
    @Nullable Workplace remove(BlockPos jobBlock) {
        return byJobBlock.remove(jobBlock);
    }

    /** Fills the save lists: every buffer that holds something, the work places of the day and the scans. */
    void save(List<WorkSave.BufferEntry> buffers, List<WorkSave.WorkPlaceEntry> workPlaces, List<SavedScan> scans) {
        byJobBlock.forEach((jobBlock, workplace) -> {
            if (!workplace.buffer().isEmpty()) {
                buffers.add(new WorkSave.BufferEntry(jobBlock, workplace.buffer()));
            }
            workplace.savedWorkPlace().ifPresent(workPlaces::add);
            workplace.savedScan().ifPresent(scans::add);
        });
    }

    /**
     * Restores the saved buffers, work places and scans (status and blocked time are not saved and stay).
     *
     * @param snapshot the saved work state
     */
    void restore(WorkSave.BuffersSnapshot snapshot) {
        if (settler.level() instanceof ServerLevel level) {
            // The dropped work places of the day are free again until the next decision occupies the restored ones.
            SettlementData data = SettlementData.get(level);
            byJobBlock.keySet().forEach(jobBlock -> OccupiedPlaces.releaseJob(data, settler.getUUID(), jobBlock));
        }
        byJobBlock.values().forEach(Workplace::clearSaved);
        snapshot.entries().forEach(entry -> of(entry.jobBlock()).restoreBuffer(entry.buffer()));
        snapshot.workPlaces().forEach(entry -> of(entry.jobBlock()).restoreWorkPlace(entry));
        snapshot.scans().forEach(scan -> of(scan.jobBlock()).restoreScan(scan));
    }

    /**
     * Empties the buffers of every job without dropping or delivering them: a settler that perished loses what it
     * carried. Call before its jobs are forgotten.
     */
    void loseBuffers() {
        byJobBlock.values().forEach(workplace -> workplace.buffer().takeAll(stack -> true));
    }

    /** @return the status of that job */
    JobStatus status(BlockPos jobBlock) {
        return existing(jobBlock).map(Workplace::status).orElse(JobStatus.IDLE);
    }

    /**
     * The biome bonuses acting on the settler's job at a JobBlock today (vault {@code Systems/JobBlock.md}): read at
     * the Job's biome position once per day and place.
     *
     * @param level    the level
     * @param jobBlock a JobBlock position
     * @return the bonuses, {@link BiomeBonus#NONE} if the settler holds no job there or has no work place yet
     */
    BiomeBonus biomeBonus(ServerLevel level, BlockPos jobBlock) {
        Optional<SettlerJob> job = settler.jobAt(jobBlock);
        if (job.isEmpty()) {
            return BiomeBonus.NONE;
        }
        Job type = job.get().jobType();
        return existing(jobBlock).map(workplace -> workplace.biomeBonus(level, type))
                .orElseGet(() -> BiomeBonuses.today(level, type, jobBlock, null));
    }

    /**
     * The base job factor acting on the settler's job at a JobBlock today ({@link StationExtras}): the highest matching
     * station extra at the station of the day, read once per day and station, else the Job's job factor.
     *
     * @param level    the level
     * @param jobBlock a JobBlock position
     * @return the base job factor (the Job's own if the settler has no work place there yet; 1 without a job there)
     */
    double jobFactor(ServerLevel level, BlockPos jobBlock) {
        return settler.jobAt(jobBlock).map(job -> existing(jobBlock).map(workplace -> workplace.jobFactor(level, job.jobType()))
                .orElseGet(() -> job.jobType().jobFactor())).orElse(1.0);
    }

    /** @return the status of that job as text, naming what it is about (e.g. "Collecting – Lumberjack") */
    Component statusText(BlockPos jobBlock) {
        return existing(jobBlock).map(workplace -> workplace.status().displayName(workplace.statusSubject()))
                .orElseGet(JobStatus.IDLE::displayName);
    }

    /** @return the latest scan of that job, empty before the first scan is ready (or without that job) */
    Optional<ScanResult> scan(BlockPos jobBlock) {
        return existing(jobBlock).map(Workplace::scan);
    }

    /**
     * A found resource of a JobBlock was included again: a job paused with "All resources excluded" or "Nothing to
     * produce" checks again at the next decision instead of after its 30 s.
     *
     * @param jobBlock the JobBlock
     */
    void recheckExcluded(BlockPos jobBlock) {
        existing(jobBlock).filter(workplace -> workplace.status() == JobStatus.ALL_EXCLUDED
                || workplace.status() == JobStatus.NOTHING_TO_PRODUCE).ifPresent(Workplace::unblock);
    }
}
