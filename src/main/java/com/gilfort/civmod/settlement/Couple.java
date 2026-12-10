package com.gilfort.civmod.settlement;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;

/**
 * A man and a woman whose beds stand side by side (vault {@code Systems/Children.md}), saved with their settlement.
 *
 * @param man   the man's UUID
 * @param woman the woman's UUID
 */
public record Couple(UUID man, UUID woman) {

    /** Save codec. */
    static final Codec<Couple> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("man").forGetter(Couple::man),
            UUIDUtil.CODEC.fieldOf("woman").forGetter(Couple::woman)
    ).apply(instance, Couple::new));

    /**
     * @param settler a settler UUID
     * @return whether the settler is one of the two
     */
    public boolean has(UUID settler) {
        return man.equals(settler) || woman.equals(settler);
    }

    /**
     * @param settler one of the two
     * @return the other one
     */
    public UUID partnerOf(UUID settler) {
        return man.equals(settler) ? woman : man;
    }
}
