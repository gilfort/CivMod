package com.gilfort.civmod.origin;

import java.util.Optional;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.chronicle.Chronicle;
import com.mojang.serialization.Codec;

import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * What a settler carries of its past (vault {@code Systems/Settler Origin.md}, {@code Systems/Chronicle.md}): the {@link SettlerOrigin}
 * it arrived with, its {@link Chronicle} and its {@link Education} level. The settler holds one of these like it holds its skills and
 * its food; the saving of these values lives here.
 */
public final class SettlerPast {

    /** The key of the chronicle in the save of a settler. */
    public static final String CHRONICLE_KEY = "chronicle";
    private static final String EDUCATION_KEY = "education";
    private static final Codec<Integer> EDUCATION_CODEC = Codec.intRange(0, Education.MAX_LEVEL);

    /** The origin of the settler; empty for settlers from before the origins and for hand-built test settlers. */
    private Optional<SettlerOrigin> origin = Optional.empty();
    /** The diary and the marks of what the settler has told; empty for a settler without a story yet. */
    private Chronicle chronicle = Chronicle.EMPTY;
    private int education;

    /**
     * @return the settler's origin, empty if it arrived before the origins existed
     */
    public Optional<SettlerOrigin> origin() {
        return origin;
    }

    /**
     * @return the birthplace, parents and generation of a settler born in a settlement, empty for every other
     */
    public Optional<Lineage> lineage() {
        return origin.flatMap(SettlerOrigin::lineage);
    }

    /**
     * @param origin the settler's origin (set by {@code Origins} when the settler arrives)
     */
    public void setOrigin(SettlerOrigin origin) {
        this.origin = Optional.of(origin);
    }

    /**
     * @return the settler's education level, 0 to {@link Education#MAX_LEVEL}
     */
    public int education() {
        return education;
    }

    /**
     * @param level the education level, 0 to {@link Education#MAX_LEVEL}
     * @throws IllegalArgumentException outside that range
     */
    public void setEducation(int level) {
        if (level < 0 || level > Education.MAX_LEVEL) {
            throw new IllegalArgumentException("No education level: " + level);
        }
        education = level;
    }

    /**
     * @return the settler's diary and the marks of what it has told
     */
    public Chronicle chronicle() {
        return chronicle;
    }

    /**
     * @param chronicle the settler's chronicle (written by {@link com.gilfort.civmod.chronicle.Diary} and the talk)
     */
    public void setChronicle(Chronicle chronicle) {
        this.chronicle = chronicle;
    }

    /**
     * Replaces the chronicle with a changed copy of itself, e.g. {@code updateChronicle(chronicle -> chronicle.withTold(slot))}.
     *
     * @param change gets the current chronicle and returns the new one
     */
    public void updateChronicle(UnaryOperator<Chronicle> change) {
        chronicle = change.apply(chronicle);
    }

    /**
     * Writes the origin (if there is one), the chronicle and the education level into the settler's save.
     *
     * @param output the save
     */
    public void save(ValueOutput output) {
        origin.ifPresent(value -> output.store("origin", SettlerOrigin.CODEC, value));
        output.store(CHRONICLE_KEY, Chronicle.CODEC, chronicle);
        output.store(EDUCATION_KEY, EDUCATION_CODEC, education);
    }

    /**
     * Reads these values back; a save without them gives a settler without origin, an empty chronicle and no education.
     *
     * @param input the save
     */
    public void load(ValueInput input) {
        origin = input.read("origin", SettlerOrigin.CODEC);
        chronicle = input.read(CHRONICLE_KEY, Chronicle.CODEC).orElse(Chronicle.EMPTY);
        education = input.read(EDUCATION_KEY, EDUCATION_CODEC).orElse(0);
    }
}
