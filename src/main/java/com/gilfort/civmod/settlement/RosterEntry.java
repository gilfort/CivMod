package com.gilfort.civmod.settlement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;

/**
 * What a settlement last saw of one of its settlers, as the Roster tab of the Administrator window lists it (vault
 * {@code Jobs/Administrator.md}). It is saved with the settlement, so an unloaded settler is listed too.
 *
 * @param name    the settler's name
 * @param jobs    the Jobs it holds, in priority order
 * @param missing the names of the needs it misses: those of its tier and below, and its tool needs
 * @param administration its post as Administrator, empty without that Job
 */
public record RosterEntry(Component name, List<JobLevel> jobs, List<Component> missing, Optional<Administration> administration) {

    /**
     * What the settlement needs to know of an Administrator, also while it is not loaded (vault {@code Jobs/Administrator.md}).
     *
     * @param window the time window of the Job
     * @param away   whether it was last seen at something else during its shift: another Job, an Infirmary, foraging or a
     *               Book of Knowledge
     */
    public record Administration(Optional<TimeWindow> window, boolean away) {

        private static final Codec<Administration> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                TimeWindow.CODEC.optionalFieldOf("window").forGetter(Administration::window),
                Codec.BOOL.optionalFieldOf("away", false).forGetter(Administration::away)
        ).apply(instance, Administration::new));

        private static final StreamCodec<ByteBuf, Administration> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.optional(TimeWindow.STREAM_CODEC), Administration::window,
                ByteBufCodecs.BOOL, Administration::away,
                Administration::new);
    }

    /**
     * A Job of a settler. The Job is kept by its id, so a save still loads when the addon that added it is gone.
     *
     * @param job   the id of the Job
     * @param level the settler's skill level in it
     * @param tiers the tiers it has of the Job's improvements, which say what it can teach while it is not loaded
     */
    public record JobLevel(Identifier job, int level, Map<Identifier, Integer> tiers) {

        private static final Codec<JobLevel> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("job").forGetter(JobLevel::job),
                Codec.INT.fieldOf("level").forGetter(JobLevel::level),
                Codec.unboundedMap(Identifier.CODEC, ExtraCodecs.POSITIVE_INT).optionalFieldOf("tiers", Map.of()).forGetter(JobLevel::tiers)
        ).apply(instance, JobLevel::new));

        private static final StreamCodec<RegistryFriendlyByteBuf, JobLevel> STREAM_CODEC = StreamCodec.composite(
                Identifier.STREAM_CODEC, JobLevel::job,
                ByteBufCodecs.VAR_INT, JobLevel::level,
                ByteBufCodecs.map(HashMap::new, Identifier.STREAM_CODEC, ByteBufCodecs.VAR_INT), JobLevel::tiers,
                JobLevel::new);

        /** Copies the map. */
        public JobLevel {
            tiers = Map.copyOf(tiers);
        }

        /**
         * A Job without improvements.
         *
         * @param job   the id of the Job
         * @param level the settler's skill level in it
         */
        public JobLevel(Identifier job, int level) {
            this(job, level, Map.of());
        }
    }

    /** Save codec. */
    static final Codec<RosterEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ComponentSerialization.CODEC.fieldOf("name").forGetter(RosterEntry::name),
            JobLevel.CODEC.listOf().optionalFieldOf("jobs", List.of()).forGetter(RosterEntry::jobs),
            ComponentSerialization.CODEC.listOf().optionalFieldOf("missing", List.of()).forGetter(RosterEntry::missing),
            Administration.CODEC.optionalFieldOf("administration").forGetter(RosterEntry::administration)
    ).apply(instance, RosterEntry::new));

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, RosterEntry> STREAM_CODEC = StreamCodec.composite(
            ComponentSerialization.STREAM_CODEC, RosterEntry::name,
            JobLevel.STREAM_CODEC.apply(ByteBufCodecs.list()), RosterEntry::jobs,
            ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list()), RosterEntry::missing,
            ByteBufCodecs.optional(Administration.STREAM_CODEC), RosterEntry::administration,
            RosterEntry::new);

    /**
     * @param job the id of a Job
     * @return the settler's skill level in it, 0 if it does not hold the Job
     */
    public int level(Identifier job) {
        return jobs.stream().filter(held -> held.job().equals(job)).mapToInt(JobLevel::level).findFirst().orElse(0);
    }

    /** This entry with another post as Administrator. */
    RosterEntry withAdministration(Optional<Administration> post) {
        return new RosterEntry(name, jobs, missing, post);
    }

    /**
     * A settler that is no Administrator.
     *
     * @param name    the settler's name
     * @param jobs    the Jobs it holds, in priority order
     * @param missing the names of the needs it misses
     */
    public RosterEntry(Component name, List<JobLevel> jobs, List<Component> missing) {
        this(name, jobs, missing, Optional.empty());
    }

    /**
     * @param name           the settler's name
     * @param jobs           the Jobs it holds, in priority order
     * @param missing        the names of the needs it misses
     * @param administration its post as Administrator
     */
    public RosterEntry {
        jobs = List.copyOf(jobs);
        missing = List.copyOf(missing);
    }
}
