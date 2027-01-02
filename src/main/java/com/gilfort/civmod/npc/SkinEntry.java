package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.origin.Gender;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;

/**
 * One skin of the pool, a file {@code data/<namespace>/civmod_skins/<name>.json} whose id is the id of the skin (vault
 * {@code Systems/Look.md}). The name is free; what a skin is for is said by these fields.
 *
 * @param type   the skin type (Plains, Taiga, ...), which a child takes from a parent
 * @param gender whom the skin fits
 * @param beard  whether it shows a beard, which no child wears
 * @param elder  whether it shows grey hair, which no child and no grown-up boy draws
 * @param race   the race that draws it
 */
public record SkinEntry(Identifier type, SkinGender gender, boolean beard, boolean elder, Identifier race) {

    static final Codec<SkinEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("type").forGetter(SkinEntry::type),
            SkinGender.CODEC.optionalFieldOf("gender", SkinGender.NEUTRAL).forGetter(SkinEntry::gender),
            Codec.BOOL.optionalFieldOf("beard", false).forGetter(SkinEntry::beard),
            Codec.BOOL.optionalFieldOf("elder", false).forGetter(SkinEntry::elder),
            Identifier.CODEC.fieldOf("race").forGetter(SkinEntry::race)
    ).apply(instance, SkinEntry::new));

    /** Whom a skin fits: one gender or both. */
    public enum SkinGender implements StringRepresentable {
        MALE("male"), FEMALE("female"), NEUTRAL("neutral");

        static final Codec<SkinGender> CODEC = StringRepresentable.fromEnum(SkinGender::values);

        private final String serializedName;

        SkinGender(String serializedName) {
            this.serializedName = serializedName;
        }

        /**
         * @param gender a settler's gender, empty for a skin that is for both
         * @return the tag of a skin for that gender
         */
        public static SkinGender of(Optional<Gender> gender) {
            return gender.map(given -> given == Gender.MALE ? MALE : FEMALE).orElse(NEUTRAL);
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }

    /**
     * @param settler a settler's gender, empty if it has none
     * @return whether the skin fits it; without a gender every skin does
     */
    public boolean fits(Optional<Gender> settler) {
        return settler.isEmpty() || gender == SkinGender.NEUTRAL || gender == SkinGender.of(settler);
    }
}
