package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.registry.ModJobs;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The numbers of the Enchanter that a datapack can set in its job file ({@code enchanter} in {@code civmod_jobs/<job>.json},
 * see {@link JobBalancing}). A later file replaces what it names.
 *
 * @param bookCap how many enchanted books the Home Clerk store holds before the Enchanter stops making more ({@code book_cap};
 *                0 makes none)
 */
public record EnchanterNumbers(Optional<Integer> bookCap) {

    /** The most books a file can let the Enchanter stock. */
    private static final int MAX_BOOK_CAP = 10_000;
    /** Not measured yet (vault {@code Jobs/Enchanter.md}). */
    private static final int DEFAULT_BOOK_CAP = 20;

    /** Nothing set. */
    public static final EnchanterNumbers NONE = new EnchanterNumbers(Optional.empty());

    /** Codec of the {@code enchanter} object. */
    public static final Codec<EnchanterNumbers> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, MAX_BOOK_CAP).optionalFieldOf("book_cap").forGetter(EnchanterNumbers::bookCap)
    ).apply(instance, EnchanterNumbers::new));

    /**
     * @param job a job
     * @return the numbers its job file sets, {@link #NONE} without any
     */
    static EnchanterNumbers of(Job job) {
        return JobBalancing.of(job).enchanter().orElse(NONE);
    }

    /**
     * @return how many enchanted books the Home Clerk store holds before the Enchanter stops making more, as the Enchanter's
     *         job file sets it
     */
    public static int currentBookCap() {
        return of(ModJobs.ENCHANTER.get()).bookCap.orElse(DEFAULT_BOOK_CAP);
    }

    /**
     * @param earlier the numbers of the files before
     * @return these numbers, with what they leave open taken from the earlier ones
     */
    EnchanterNumbers over(EnchanterNumbers earlier) {
        return new EnchanterNumbers(bookCap.or(earlier::bookCap));
    }
}
