package com.gilfort.civmod.settlement;

import com.mojang.serialization.Codec;

import net.minecraft.util.StringRepresentable;

/**
 * Where a dead settler is, as a {@link DeadRecord} knows it.
 */
public enum DeadState implements StringRepresentable {

    /** The corpse lies in the world. */
    CORPSE("corpse"),
    /** An Undertaker carries it. */
    CARRIED("carried"),
    /** It lies under a Gravestone. */
    GRAVE("grave");

    /** Save codec. */
    public static final Codec<DeadState> CODEC = StringRepresentable.fromEnum(DeadState::values);

    private final String key;

    DeadState(String key) {
        this.key = key;
    }

    @Override
    public String getSerializedName() {
        return key;
    }
}
