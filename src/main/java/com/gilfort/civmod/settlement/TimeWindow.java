package com.gilfort.civmod.settlement;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The hours a settler works one job in, set by the player (vault {@code Systems/Jobs.md}): from the start of the first hour
 * to the start of the last one, in whole hours of the clock. A window only limits the work day, it never extends it.
 *
 * @param from the first hour, 06 to 19
 * @param to   the hour it ends, later than {@code from}, at most 20
 */
public record TimeWindow(int from, int to) {

    /** The earliest hour a window may start: day time 0. */
    public static final int FIRST_HOUR = 6;

    /** The latest hour a window may end. */
    public static final int LAST_HOUR = 20;

    /** The window a player starts from when setting one. */
    public static final TimeWindow ALL_DAY = new TimeWindow(FIRST_HOUR, LAST_HOUR);

    /** Save codec; a window outside the range is an error. */
    public static final Codec<TimeWindow> CODEC = RecordCodecBuilder.<TimeWindow>create(instance -> instance.group(
            Codec.INT.fieldOf("from").forGetter(TimeWindow::from),
            Codec.INT.fieldOf("to").forGetter(TimeWindow::to)
    ).apply(instance, TimeWindow::new)).validate(window -> window.isValid() ? DataResult.success(window)
            : DataResult.error(() -> "Not a time window: " + window.from + " to " + window.to));

    /** Network codec; the receiver checks {@link #isValid}. */
    public static final StreamCodec<ByteBuf, TimeWindow> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, TimeWindow::from,
            ByteBufCodecs.VAR_INT, TimeWindow::to,
            TimeWindow::new);

    /**
     * @param job a job
     * @return whether the player may set a window for it: Guard and Mission jobs have none
     */
    public static boolean allowedFor(Job job) {
        return job.category() != JobCategory.GUARD && job.category() != JobCategory.MISSION;
    }

    /** @return whether the hours are in range and the end is later than the start */
    public boolean isValid() {
        return from >= FIRST_HOUR && to <= LAST_HOUR && from < to;
    }

    /** @return the day time (0 = 06:00) the window opens */
    public long start() {
        return (from - FIRST_HOUR) * DayClock.HOUR_TICKS;
    }

    /** @return the day time it closes; that moment is outside */
    public long end() {
        return (to - FIRST_HOUR) * DayClock.HOUR_TICKS;
    }

    /**
     * @param dayTime a day time
     * @return whether it lies inside the window
     */
    public boolean covers(long dayTime) {
        return dayTime >= start() && dayTime < end();
    }

    /**
     * @param first the first day time of a span
     * @param last  the day time the span ends
     * @return whether the window and the span share any time
     */
    public boolean overlaps(long first, long last) {
        return first < end() && last > start();
    }

    /**
     * @param window a window, empty for none
     * @param dayTime a day time
     * @return whether a job with that window may be worked then: without a window always
     */
    public static boolean allows(Optional<TimeWindow> window, long dayTime) {
        return window.map(found -> found.covers(dayTime)).orElse(true);
    }

    /** @return the hours as text, e.g. "08:00 - 15:00" */
    public Component text() {
        return Component.translatable("civmod.gui.settler.job.hours.range", clock(from), clock(to));
    }

    /**
     * @param hour an hour of the day
     * @return the hour as a clock time, e.g. "08:00"
     */
    public static Component clock(int hour) {
        return Component.literal((hour < 10 ? "0" : "") + hour + ":00");
    }
}
