package com.gilfort.civmod.improvement;

import java.io.Reader;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobImprovement;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModImprovements;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The improvements there are: the ones add-ons register ({@link JobImprovement}) and the ones read from
 * {@code data/<namespace>/civmod_improvements/}. A file replaces a registration of the same id, and of several files the one of
 * the highest pack counts. What a settler has of them is its {@link SettlerImprovements}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class Improvements {

    /** Faster collecting and producing. */
    public static final Identifier QUICK_WORK = CivMod.id("quick_work");
    /** Less wear on the tools and weapons used. */
    public static final Identifier CAREFUL_HANDS = CivMod.id("careful_hands");
    /** Less hunger from work. */
    public static final Identifier HEARTY_WORKER = CivMod.id("hearty_worker");
    /** Faster walking while the job is the active one. */
    public static final Identifier BRISK_STEP = CivMod.id("brisk_step");
    /** A larger share of the Researcher for the improvements it studies for. */
    public static final Identifier DEEP_STUDY = CivMod.id("deep_study");

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_improvements");
    private static Map<Identifier, Improvement> current = Map.of();

    private Improvements() {
    }

    /**
     * @param id the id of an improvement
     * @return the improvement, empty if no pack has it
     */
    public static Optional<Improvement> get(Identifier id) {
        return Optional.ofNullable(current.get(id));
    }

    /**
     * @param id  the id of an improvement
     * @param job a Job
     * @return the improvement, empty if no pack has it for that Job
     */
    public static Optional<Improvement> get(Identifier id, Job job) {
        return get(id).filter(found -> found.isFor(job));
    }

    /**
     * @param job a Job
     * @return the improvements a settler can research for it, ordered by id
     */
    public static Map<Identifier, Improvement> forJob(Job job) {
        Map<Identifier, Improvement> found = new LinkedHashMap<>();
        current.forEach((id, improvement) -> {
            if (improvement.isFor(job)) {
                found.put(id, improvement);
            }
        });
        return found;
    }

    /**
     * What an improvement changes for a settler in a piece of work: only while the settler holds that job at that JobBlock,
     * so a Laborer's help gets nothing.
     *
     * @param settler     the settler
     * @param job         the job it works in
     * @param improvement the id of the improvement
     * @return the share, 0.2 for 20 %; 0 without a tier
     */
    public static double share(Settler settler, SettlerJob job, Identifier improvement) {
        boolean held = settler.getJobs().stream()
                .anyMatch(own -> own.jobType() == job.jobType() && own.jobBlock().equals(job.jobBlock()));
        if (!held) {
            return 0.0;
        }
        return get(improvement, job.jobType())
                .map(found -> found.percentPerTier() * settler.getImprovements().tier(job.jobType(), improvement) / 100.0)
                .orElse(0.0);
    }

    /** A registration as the improvement it is; what a tier changes is the add-on's business, so CivMod has no percentage. */
    private static Improvement registered(JobImprovement improvement) {
        return new Improvement(0, improvement.tiers().stream().map(tier -> new Improvement.Tier(tier.cost(), tier.minSkill())).toList(),
                improvement.categories(), improvement.jobs());
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(CivMod.id("improvements"), new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<Map<Identifier, Improvement>> {

        @Override
        protected Map<Identifier, Improvement> prepare(ResourceManager manager, ProfilerFiller profiler) {
            Map<Identifier, Improvement> found = new TreeMap<>();
            ModImprovements.REGISTRY.entrySet()
                    .forEach(entry -> found.put(entry.getKey().identifier(), registered(entry.getValue())));
            FILES.listMatchingResources(manager).forEach((file, resource) -> {
                try (Reader reader = resource.openAsReader()) {
                    found.put(FILES.fileToId(file), Improvement.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(reader)).getOrThrow());
                } catch (Exception e) {
                    CivMod.LOGGER.error("Invalid improvement {} from pack {}, leaving it out", file, resource.sourcePackId(), e);
                }
            });
            return found;
        }

        @Override
        protected void apply(Map<Identifier, Improvement> prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = Collections.unmodifiableMap(prepared);
        }
    }
}
