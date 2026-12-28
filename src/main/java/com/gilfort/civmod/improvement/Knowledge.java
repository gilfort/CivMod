package com.gilfort.civmod.improvement;

import java.util.HashMap;
import java.util.Map;

import com.gilfort.civmod.api.Job;
import com.mojang.serialization.Codec;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * Tiers of improvements per Job, as a Book of Knowledge holds them.
 *
 * @param tiers the tier per improvement per Job, all above 0
 */
public record Knowledge(Map<Job, Map<Identifier, Integer>> tiers) {

    /** Saved form. */
    public static final Codec<Knowledge> CODEC = Codec.unboundedMap(Job.CODEC,
            Codec.unboundedMap(Identifier.CODEC, ExtraCodecs.POSITIVE_INT)).xmap(Knowledge::new, Knowledge::tiers);

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, Knowledge> STREAM_CODEC = ByteBufCodecs.fromCodecWithRegistries(CODEC);

    /** Copies the maps. */
    public Knowledge {
        Map<Job, Map<Identifier, Integer>> copy = new HashMap<>();
        tiers.forEach((job, improvements) -> copy.put(job, Map.copyOf(improvements)));
        tiers = Map.copyOf(copy);
    }

    /**
     * @param improvements what a settler has learned
     * @return every tier it has, in all Jobs
     */
    public static Knowledge of(SettlerImprovements improvements) {
        Knowledge knowledge = new Knowledge(Map.of());
        for (Map.Entry<Job, SettlerImprovements.Learned> job : improvements.snapshot().entrySet()) {
            for (Map.Entry<Identifier, SettlerImprovements.Progress> entry : job.getValue().improvements().entrySet()) {
                knowledge = knowledge.with(job.getKey(), entry.getKey(), entry.getValue().tier());
            }
        }
        return knowledge;
    }

    /**
     * @param job         a Job
     * @param improvement the id of an improvement
     * @param tier        a tier
     * @return this knowledge with that tier; the higher tier stays
     */
    public Knowledge with(Job job, Identifier improvement, int tier) {
        if (tier <= tiers.getOrDefault(job, Map.of()).getOrDefault(improvement, 0)) {
            return this;
        }
        Map<Job, Map<Identifier, Integer>> changed = new HashMap<>(tiers);
        Map<Identifier, Integer> ofJob = new HashMap<>(changed.getOrDefault(job, Map.of()));
        ofJob.put(improvement, tier);
        changed.put(job, ofJob);
        return new Knowledge(changed);
    }

    /** @return whether there is nothing in it */
    public boolean isEmpty() {
        return tiers.isEmpty();
    }
}
