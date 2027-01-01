package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/**
 * The saved work state of a settler's Settler Shell ({@link SettlerWork#snapshot}, {@link SettlerWork#restore}): buffers, the
 * work places of the day, scans, catch-up, the reserved or current mission and a Netherminer's trips. The settler stores it under {@code buffers}.
 */
public final class WorkSave {

    /** Save codec of the per-job buffers. */
    private static final Codec<List<BufferEntry>> BUFFERS_CODEC = RecordCodecBuilder.<BufferEntry>create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("job_block").forGetter(BufferEntry::jobBlock),
            JobBuffer.CODEC.fieldOf("items").forGetter(BufferEntry::buffer)
    ).apply(instance, BufferEntry::new)).listOf();

    private WorkSave() {
    }

    /**
     * A saved buffer.
     *
     * @param jobBlock the JobBlock of the job
     * @param buffer   the buffer
     */
    public record BufferEntry(BlockPos jobBlock, JobBuffer buffer) {
    }

    /**
     * Catch-up bookkeeping saved with the settler.
     *
     * @param activeClock the clock at saving (the settler was active until then)
     * @param from        start of missed time not caught up yet, -1 if none
     * @param to          end of that missed time
     */
    public record CatchUpState(long activeClock, long from, long to) {
        /** Save codec. */
        public static final Codec<CatchUpState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("active_clock").forGetter(CatchUpState::activeClock),
                Codec.LONG.optionalFieldOf("from", -1L).forGetter(CatchUpState::from),
                Codec.LONG.optionalFieldOf("to", -1L).forGetter(CatchUpState::to)
        ).apply(instance, CatchUpState::new));

        /** No catch-up information (older saves). */
        public static final CatchUpState NONE = new CatchUpState(-1L, -1L, -1L);
    }

    /**
     * The work place of the day of a job.
     *
     * @param jobBlock the JobBlock of the job
     * @param poi      the work place
     * @param day      the day it was chosen for
     * @param biome    the biome its biome bonuses were read at that day, empty if they were not read yet
     */
    public record WorkPlaceEntry(BlockPos jobBlock, BlockPos poi, long day, Optional<ResourceKey<Biome>> biome) {
        /** Save codec. */
        public static final Codec<WorkPlaceEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BlockPos.CODEC.fieldOf("job_block").forGetter(WorkPlaceEntry::jobBlock),
                BlockPos.CODEC.fieldOf("poi").forGetter(WorkPlaceEntry::poi),
                Codec.LONG.fieldOf("day").forGetter(WorkPlaceEntry::day),
                ResourceKey.codec(Registries.BIOME).optionalFieldOf("biome").forGetter(WorkPlaceEntry::biome)
        ).apply(instance, WorkPlaceEntry::new));

        /**
         * A work place whose biome was not read yet.
         *
         * @param jobBlock the JobBlock of the job
         * @param poi      the work place
         * @param day      the day it was chosen for
         */
        public WorkPlaceEntry(BlockPos jobBlock, BlockPos poi, long day) {
            this(jobBlock, poi, day, Optional.empty());
        }
    }

    /**
     * Saved work state: buffers, the work places of the day, scans, catch-up and the reserved or current mission.
     *
     * @param entries    the buffers
     * @param workPlaces the work places of the day
     * @param scans      the scans
     * @param catchUp    the catch-up bookkeeping
     * @param trip       the reserved or current mission
     * @param carried    the dead settler an Undertaker carries
     * @param nether     a Netherminer's trips
     */
    public record BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp,
            Optional<MissionTrip> trip, Optional<CarriedDead> carried, Optional<NetherState> nether) {

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         * @param scans      the scans
         * @param catchUp    the catch-up bookkeeping
         * @param trip       the reserved or current mission
         * @param carried    the dead settler an Undertaker carries
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp,
                Optional<MissionTrip> trip, Optional<CarriedDead> carried) {
            this(entries, workPlaces, scans, catchUp, trip, carried, Optional.empty());
        }

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         * @param scans      the scans
         * @param catchUp    the catch-up bookkeeping
         * @param trip       the reserved or current mission
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp,
                Optional<MissionTrip> trip) {
            this(entries, workPlaces, scans, catchUp, trip, Optional.empty());
        }

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces) {
            this(entries, workPlaces, List.of(), CatchUpState.NONE);
        }

        /**
         * @param entries    the buffers
         * @param workPlaces the work places of the day
         * @param scans      the scans
         * @param catchUp    the catch-up bookkeeping
         */
        public BuffersSnapshot(List<BufferEntry> entries, List<WorkPlaceEntry> workPlaces, List<SavedScan> scans, CatchUpState catchUp) {
            this(entries, workPlaces, scans, catchUp, Optional.empty());
        }

        private static final Codec<BuffersSnapshot> CURRENT = RecordCodecBuilder.create(instance -> instance.group(
                BUFFERS_CODEC.optionalFieldOf("buffers", List.of()).forGetter(BuffersSnapshot::entries),
                WorkPlaceEntry.CODEC.listOf().optionalFieldOf("work_places", List.of()).forGetter(BuffersSnapshot::workPlaces),
                SavedScan.CODEC.listOf().optionalFieldOf("scans", List.of()).forGetter(BuffersSnapshot::scans),
                CatchUpState.CODEC.optionalFieldOf("catch_up", CatchUpState.NONE).forGetter(BuffersSnapshot::catchUp),
                MissionTrip.CODEC.optionalFieldOf("mission").forGetter(BuffersSnapshot::trip),
                CarriedDead.CODEC.optionalFieldOf("carried").forGetter(BuffersSnapshot::carried),
                NetherState.CODEC.optionalFieldOf("nether").forGetter(BuffersSnapshot::nether)
        ).apply(instance, BuffersSnapshot::new));

        /** Save codec; also reads the earlier format (a plain list of buffers). */
        public static final Codec<BuffersSnapshot> CODEC = Codec.withAlternative(CURRENT,
                BUFFERS_CODEC.xmap(entries -> new BuffersSnapshot(entries, List.of()), BuffersSnapshot::entries));
    }
}
