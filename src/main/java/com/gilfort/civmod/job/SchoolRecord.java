package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;

/**
 * What a settler keeps of school (vault {@code Systems/Children.md}): a child its lessons of one day, a Teacher the day it was
 * last paid.
 *
 * @param lesson  the school day of a child, once it sat in class with a Teacher
 * @param paidDay the last day a Teacher earned EXP for teaching, {@link #NEVER} before the first
 */
public record SchoolRecord(Optional<Lesson> lesson, long paidDay) {

    /** {@link #paidDay} of a settler that never was paid for teaching. */
    public static final long NEVER = -1L;
    /** A settler that never had to do with school. */
    public static final SchoolRecord NONE = new SchoolRecord(Optional.empty(), NEVER);

    /** Save codec. */
    public static final Codec<SchoolRecord> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Lesson.CODEC.optionalFieldOf("lesson").forGetter(SchoolRecord::lesson),
            Codec.LONG.optionalFieldOf("paid_day", NEVER).forGetter(SchoolRecord::paidDay)
    ).apply(instance, SchoolRecord::new));

    /**
     * The school day of a child. The Teacher, its level and the desk are those of the latest time in class.
     *
     * @param day          the day
     * @param ticks        the ticks the child sat in class while the Teacher was at work
     * @param teacher      the Teacher
     * @param desk         the Teacher's Desk
     * @param teacherLevel the level the Teacher worked at: its skill, at most what the desk and its needs allow
     * @param closed       whether the day has been judged: it is judged once
     */
    public record Lesson(long day, int ticks, UUID teacher, BlockPos desk, int teacherLevel, boolean closed) {

        static final Codec<Lesson> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.LONG.fieldOf("day").forGetter(Lesson::day),
                Codec.INT.fieldOf("ticks").forGetter(Lesson::ticks),
                UUIDUtil.CODEC.fieldOf("teacher").forGetter(Lesson::teacher),
                BlockPos.CODEC.fieldOf("desk").forGetter(Lesson::desk),
                Codec.INT.fieldOf("teacher_level").forGetter(Lesson::teacherLevel),
                Codec.BOOL.fieldOf("closed").forGetter(Lesson::closed)
        ).apply(instance, Lesson::new));

        Lesson close() {
            return new Lesson(day, ticks, teacher, desk, teacherLevel, true);
        }
    }
}
