package com.gilfort.civmod.job;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.util.ExtraCodecs;

/**
 * The writing or reading of a Book of Knowledge in progress; a book with knowledge is read, one without is written.
 *
 * @param book  the mark on the book in the settler's pockets
 * @param ticks the time spent on it
 */
public record BookTask(UUID book, int ticks) {

    /** Saved form. */
    public static final Codec<BookTask> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("book").forGetter(BookTask::book),
            ExtraCodecs.NON_NEGATIVE_INT.fieldOf("ticks").forGetter(BookTask::ticks)
    ).apply(instance, BookTask::new));
}
