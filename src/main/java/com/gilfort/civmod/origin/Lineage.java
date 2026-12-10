package com.gilfort.civmod.origin;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.resources.Identifier;

/**
 * What a settler born in a settlement has from its birth (vault {@code Systems/Children.md}), kept in its {@link SettlerOrigin}.
 * The names are kept as they were at the birth: a parent may be dead or unloaded when they are shown.
 *
 * @param settlement  the settlement it was born in
 * @param mother      the mother's name
 * @param father      the father's name
 * @param generation  1 for a settler that came from outside, so 2 or more here: one above the higher of its parents
 * @param disposition its natural disposition, {@link #MIN_DISPOSITION} to {@link #MAX_DISPOSITION}
 * @param talent      the Job it inherited a talent for, empty if neither parent had trained one
 */
public record Lineage(Component settlement, Component mother, Component father, int generation, int disposition,
        Optional<Identifier> talent) {

    /** The lowest natural disposition. */
    public static final int MIN_DISPOSITION = 1;
    /** The highest natural disposition. */
    public static final int MAX_DISPOSITION = 5;

    /** Save codec. */
    static final Codec<Lineage> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ComponentSerialization.CODEC.fieldOf("settlement").forGetter(Lineage::settlement),
            ComponentSerialization.CODEC.fieldOf("mother").forGetter(Lineage::mother),
            ComponentSerialization.CODEC.fieldOf("father").forGetter(Lineage::father),
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("generation").forGetter(Lineage::generation),
            Codec.intRange(MIN_DISPOSITION, MAX_DISPOSITION).fieldOf("disposition").forGetter(Lineage::disposition),
            Identifier.CODEC.optionalFieldOf("talent").forGetter(Lineage::talent)
    ).apply(instance, Lineage::new));

    /**
     * @return the text parameters of the words of this birth, for {@link OriginText#born}
     */
    public List<String> params() {
        return List.of(mother.getString(), father.getString(), settlement.getString(), Integer.toString(generation));
    }
}
