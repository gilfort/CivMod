package com.gilfort.civmod.settlement;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.api.Job;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * A settler on an apprentice place of a JobBlock ({@link Apprentices}). It is kept on the JobBlock, so the master can pass
 * something on while the apprentice is not loaded.
 *
 * @param id   the settler UUID
 * @param name the settler name (for display while it is unloaded)
 * @param job  the Job it learns
 * @param owed hundredths of EXP the master earned for it that it has not received yet
 * @param known the tiers of the master as last seen, empty before anybody saw them
 */
public record Apprentice(UUID id, String name, Job job, int owed, Optional<Map<Identifier, Integer>> known) {

    static final Codec<Apprentice> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Apprentice::id),
            Codec.STRING.fieldOf("name").forGetter(Apprentice::name),
            Job.CODEC.fieldOf("job").forGetter(Apprentice::job),
            ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("owed", 0).forGetter(Apprentice::owed),
            Codec.unboundedMap(Identifier.CODEC, ExtraCodecs.POSITIVE_INT).optionalFieldOf("known").forGetter(Apprentice::known)
    ).apply(instance, Apprentice::new));

    /** Copies the map. */
    public Apprentice {
        known = known.map(Map::copyOf);
    }
}
