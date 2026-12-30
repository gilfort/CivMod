package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.settlement.TimeWindow;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * A job assigned to a settler via its JobBlock. The {@code Laborer} fallback is implicit and never stored.
 *
 * @param jobType  the job
 * @param jobBlock the position of the JobBlock offering it
 * @param auto     the "Auto" switch of a Deliveryman job: whether the Deliveryman also takes the automatic tasks; off, it
 *                 works Delivery Slips only (vault {@code Jobs/Deliveryman.md}); no meaning for other Jobs
 * @param apprentice whether the settler holds the job on an apprentice place: it does no work of its own
 * @param window     the hours the settler works the job in, empty for the whole work day
 */
public record SettlerJob(Job jobType, BlockPos jobBlock, boolean auto, boolean apprentice, Optional<TimeWindow> window) {

    /** Save codec. */
    public static final Codec<SettlerJob> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Job.CODEC.fieldOf("job").forGetter(SettlerJob::jobType),
            BlockPos.CODEC.fieldOf("block").forGetter(SettlerJob::jobBlock),
            Codec.BOOL.optionalFieldOf("auto", true).forGetter(SettlerJob::auto),
            Codec.BOOL.optionalFieldOf("apprentice", false).forGetter(SettlerJob::apprentice),
            TimeWindow.CODEC.optionalFieldOf("window").forGetter(SettlerJob::window)
    ).apply(instance, SettlerJob::new));

    /** Network codec. */
    public static final StreamCodec<ByteBuf, SettlerJob> STREAM_CODEC = StreamCodec.composite(
            Job.STREAM_CODEC, SettlerJob::jobType,
            BlockPos.STREAM_CODEC, SettlerJob::jobBlock,
            ByteBufCodecs.BOOL, SettlerJob::auto,
            ByteBufCodecs.BOOL, SettlerJob::apprentice,
            ByteBufCodecs.optional(TimeWindow.STREAM_CODEC), SettlerJob::window,
            SettlerJob::new);

    /**
     * @param jobType  the job
     * @param jobBlock the position of the JobBlock offering it
     */
    public SettlerJob(Job jobType, BlockPos jobBlock) {
        this(jobType, jobBlock, true, false, Optional.empty());
    }

    /**
     * @param jobType  the job
     * @param jobBlock the position of the JobBlock offering it
     * @return the job on an apprentice place
     */
    public static SettlerJob apprentice(Job jobType, BlockPos jobBlock) {
        return new SettlerJob(jobType, jobBlock, true, true, Optional.empty());
    }

    /**
     * @param on the wanted state of the "Auto" switch
     * @return this job with the switch set
     */
    public SettlerJob withAuto(boolean on) {
        return new SettlerJob(jobType, jobBlock, on, apprentice, window);
    }

    /**
     * @param hours the wanted window, empty for none
     * @return this job with that window
     */
    public SettlerJob withWindow(Optional<TimeWindow> hours) {
        return new SettlerJob(jobType, jobBlock, auto, apprentice, hours);
    }

    /**
     * @param dayTime a day time (0 = 06:00)
     * @return whether the settler may work the job then ({@link TimeWindow#allows})
     */
    public boolean openAt(long dayTime) {
        return TimeWindow.allows(window, dayTime);
    }
}
