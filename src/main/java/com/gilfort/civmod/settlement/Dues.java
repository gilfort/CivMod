package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.gilfort.civmod.chronicle.DiaryEntry;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;

/**
 * What came to settlers of a dimension while they were not loaded (vault {@code Systems/Children.md}, {@code Jobs/Teacher.md}):
 * lines for their diaries and, for a Teacher, school days it has not been paid for. It is saved with the dimension, by the
 * settler's UUID, and a loaded settler takes its own.
 */
public final class Dues {

    /**
     * A school day a Teacher is to be paid for.
     *
     * @param day  the school day
     * @param desk the Teacher's Desk of the lesson
     */
    public record TaughtDay(long day, BlockPos desk) {

        private static final Codec<TaughtDay> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("day").forGetter(TaughtDay::day),
                BlockPos.CODEC.fieldOf("desk").forGetter(TaughtDay::desk)
        ).apply(instance, TaughtDay::new));
    }

    /**
     * What one settler has not taken yet.
     *
     * @param diary  the diary entries, each dated with the day it was written for
     * @param taught the school days to be paid, each day once
     */
    public record Due(List<DiaryEntry> diary, List<TaughtDay> taught) {

        private static final Due NOTHING = new Due(List.of(), List.of());

        private static final Codec<Due> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                DiaryEntry.CODEC.listOf().optionalFieldOf("diary", List.of()).forGetter(Due::diary),
                TaughtDay.CODEC.listOf().optionalFieldOf("taught", List.of()).forGetter(Due::taught)
        ).apply(instance, Due::new));

        /**
         * @param diary  the diary entries
         * @param taught the school days
         */
        public Due {
            diary = List.copyOf(diary);
            taught = List.copyOf(taught);
        }
    }

    static final Codec<Map<UUID, Due>> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Due.CODEC);

    private final Map<UUID, Due> dues = new HashMap<>();
    private final Runnable changed;

    Dues(Runnable changed) {
        this.changed = changed;
    }

    void load(Map<UUID, Due> saved) {
        dues.putAll(saved);
    }

    Map<UUID, Due> saved() {
        return Map.copyOf(dues);
    }

    void clear() {
        dues.clear();
    }

    /**
     * Keeps a diary entry until the settler takes it.
     *
     * @param settler the settler's UUID
     * @param entry   the entry
     */
    public void addDiaryEntry(UUID settler, DiaryEntry entry) {
        Due due = dues.getOrDefault(settler, Due.NOTHING);
        List<DiaryEntry> diary = new ArrayList<>(due.diary());
        diary.add(entry);
        dues.put(settler, new Due(diary, due.taught()));
        changed.run();
    }

    /**
     * Keeps a school day until the Teacher takes it; a day that is kept already is not kept twice.
     *
     * @param teacher the Teacher's UUID
     * @param taught  the school day
     */
    public void addTaughtDay(UUID teacher, TaughtDay taught) {
        Due due = dues.getOrDefault(teacher, Due.NOTHING);
        if (due.taught().stream().anyMatch(kept -> kept.day() == taught.day())) {
            return;
        }
        List<TaughtDay> days = new ArrayList<>(due.taught());
        days.add(taught);
        dues.put(teacher, new Due(due.diary(), days));
        changed.run();
    }

    /**
     * Takes what is kept for a settler; also forgets it for a settler that is gone for good.
     *
     * @param settler the settler's UUID
     * @return what was kept, with empty lists if nothing was
     */
    public Due take(UUID settler) {
        Due due = dues.remove(settler);
        if (due == null) {
            return Due.NOTHING;
        }
        changed.run();
        return due;
    }
}
