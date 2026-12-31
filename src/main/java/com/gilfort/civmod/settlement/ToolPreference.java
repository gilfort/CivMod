package com.gilfort.civmod.settlement;

import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;

/**
 * Which tool the automatic supply takes and orders (vault {@code Jobs/Clerk.md}). It is chosen at a Clerk JobBlock and applies to
 * the settlers whose Home Clerk it is.
 */
public enum ToolPreference implements StringRepresentable {

    /** The highest tier the skill allows. */
    BEST("best"),
    /** The lowest tier that is enough. */
    SMALLEST("smallest");

    /** Save codec. */
    public static final Codec<ToolPreference> CODEC = StringRepresentable.fromEnum(ToolPreference::values);

    /** Network codec. */
    public static final StreamCodec<ByteBuf, ToolPreference> STREAM_CODEC = ByteBufCodecs.idMapper(index -> values()[index], ToolPreference::ordinal);

    private final String id;

    ToolPreference(String id) {
        this.id = id;
    }

    @Override
    public String getSerializedName() {
        return id;
    }

    /**
     * @return the other preference
     */
    public ToolPreference other() {
        return this == BEST ? SMALLEST : BEST;
    }

    /**
     * @return the translated name for the toggle ("Tools: best")
     */
    public Component buttonLabel() {
        return Component.translatable("civmod.gui.job_block.tool." + id);
    }
}
