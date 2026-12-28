package com.gilfort.civmod.luxury;

import java.util.Locale;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/** One kind of thing that makes a home luxurious (vault {@code Systems/Needs.md}); each counts once, however often it is there. */
public enum HomePart implements StringRepresentable {
    /** A carpet. */
    CARPET,
    /** A light. */
    LIGHT,
    /** A painting, or an item frame that holds an item. */
    PICTURE,
    /** A flower, potted or not. */
    FLOWER,
    /** A quiet sleeping place: few other beds around the own one. */
    BED_SPACING;

    /** By name, in data files and saves. */
    public static final Codec<HomePart> CODEC = StringRepresentable.fromEnum(HomePart::values);

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
