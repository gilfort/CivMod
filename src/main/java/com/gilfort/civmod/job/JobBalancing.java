package com.gilfort.civmod.job;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.FarmCurve;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * Datapack overrides of a Job's balancing values (vault {@code Systems/Jobs.md}) from
 * {@code data/<namespace>/civmod_jobs/<job>.json} for the job {@code <namespace>:<job>}. Files of all packs are merged per
 * job, later values override; values not set keep the Job's default. The settlers per JobBlock level live in
 * {@link com.gilfort.civmod.block.JobBlockSettlers}.
 *
 * @param hungerFactor work hunger factor
 * @param baseExp      base EXP per produced resource
 * @param jobFactor    factor on the shared speed formula
 * @param unlockItem   the item that unlocks the Job in a Station Types slot ({@code unlock_item})
 * @param parallelStations how many stations a Producing Job works at once, per JobBlock level from 1
 *                     ({@code parallel_stations}; levels beyond the list use its last value)
 * @param stationExtras blocks near the station of the day that replace the job factor ({@code station_extras}; a later
 *                     file replaces the whole list)
 * @param farmCurve    the farm curve of a farming Resource Collection Job ({@code farm_curve}, see {@link FarmCurve})
 * @param xp           the XP of the Job's actions ({@code xp}): replaces the defaults of its profile, a later file replaces
 *                     the whole list
 * @param domainInputShare the share of ingredient slots that puts a pattern in the Job's domain ({@code domain_input_share},
 *                     0 to 1, default 0.5, see {@link com.gilfort.civmod.settlement.DomainRule})
 * @param recipeAllow  outputs the domain test lets through ({@code recipe_allow}: item ids and {@code #tags})
 * @param recipeDeny   outputs the Job never crafts ({@code recipe_deny}: item ids and {@code #tags}); beats {@code recipe_allow}
 * @param serviceActs  the numbers of a Service Job's acts by act id ({@code service_acts}, see {@link ServiceActNumbers}); files
 *                     merge per act and field
 * @param guard        the numbers of a Guard Job ({@code guard}, see {@link GuardNumbers}); files merge per field
 * @param doctor       the numbers of the Doctor ({@code doctor}, see {@link DoctorNumbers}); files merge per field
 * @param undertaker   the numbers of the Undertaker ({@code undertaker}, see {@link UndertakerNumbers}); files merge per field
 * @param enchanter    the numbers of the Enchanter ({@code enchanter}, see {@link EnchanterNumbers}); files merge per field
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record JobBalancing(Optional<Double> hungerFactor, Optional<Integer> baseExp, Optional<Double> jobFactor, Optional<Item> unlockItem,
        Optional<List<Integer>> parallelStations, Optional<List<StationExtra>> stationExtras, Optional<FarmCurve> farmCurve, Optional<List<XpEntry>> xp,
        Optional<Double> domainInputShare, Optional<List<ExtraCodecs.TagOrElementLocation>> recipeAllow,
        Optional<List<ExtraCodecs.TagOrElementLocation>> recipeDeny, Optional<Map<String, ServiceActNumbers>> serviceActs,
        Optional<GuardNumbers> guard, Optional<DoctorNumbers> doctor, Optional<UndertakerNumbers> undertaker, Optional<EnchanterNumbers> enchanter) {

    /** Reload listener id. */
    public static final Identifier ID = CivMod.id("job_balancing");
    /** No override. */
    public static final JobBalancing NONE = new JobBalancing(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());

    private static final Codec<JobBalancing> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.doubleRange(0.0, 10.0).optionalFieldOf("hunger_factor").forGetter(JobBalancing::hungerFactor),
            Codec.intRange(0, 10000).optionalFieldOf("base_exp").forGetter(JobBalancing::baseExp),
            Codec.doubleRange(0.0, 100.0).optionalFieldOf("job_factor").forGetter(JobBalancing::jobFactor),
            BuiltInRegistries.ITEM.byNameCodec().optionalFieldOf("unlock_item").forGetter(JobBalancing::unlockItem),
            Codec.intRange(1, SettlementBlock.MAX_WORK_POINTS).listOf(1, 5).optionalFieldOf("parallel_stations").forGetter(JobBalancing::parallelStations),
            StationExtra.CODEC.listOf().optionalFieldOf("station_extras").forGetter(JobBalancing::stationExtras),
            FarmCurve.CODEC.optionalFieldOf("farm_curve").forGetter(JobBalancing::farmCurve),
            XpEntry.CODEC.listOf().optionalFieldOf("xp").forGetter(JobBalancing::xp),
            Codec.doubleRange(0.0, 1.0).optionalFieldOf("domain_input_share").forGetter(JobBalancing::domainInputShare),
            BiomeBonuses.IDS_OR_TAGS.optionalFieldOf("recipe_allow").forGetter(JobBalancing::recipeAllow),
            BiomeBonuses.IDS_OR_TAGS.optionalFieldOf("recipe_deny").forGetter(JobBalancing::recipeDeny),
            Codec.unboundedMap(Codec.STRING, ServiceActNumbers.CODEC).optionalFieldOf("service_acts").forGetter(JobBalancing::serviceActs),
            GuardNumbers.CODEC.optionalFieldOf("guard").forGetter(JobBalancing::guard),
            DoctorNumbers.CODEC.optionalFieldOf("doctor").forGetter(JobBalancing::doctor),
            UndertakerNumbers.CODEC.optionalFieldOf("undertaker").forGetter(JobBalancing::undertaker),
            EnchanterNumbers.CODEC.optionalFieldOf("enchanter").forGetter(JobBalancing::enchanter)
    ).apply(instance, JobBalancing::new));

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_jobs");
    private static Map<Job, JobBalancing> current = Map.of();

    /**
     * @param job a job
     * @return the loaded overrides of that job
     */
    public static JobBalancing of(Job job) {
        return current.getOrDefault(job, NONE);
    }

    /**
     * @param job a Guard Job
     * @return the EXP one point of a killed mob's max health is worth per level of the Guard Post, the default when the job file
     *         sets none
     */
    public static double killExpPerHealth(Job job) {
        return of(job).guard().orElse(GuardNumbers.NONE).killExpPerHealthOrDefault();
    }

    /**
     * Puts loaded overrides in place of the current ones, and makes what was derived from them ({@link ServiceActs}) start
     * anew. The datapack reload calls it; GameTests use it to play a reload.
     *
     * @param loaded the overrides by job
     */
    public static void install(Map<Job, JobBalancing> loaded) {
        current = Map.copyOf(loaded);
        ServiceActs.reloaded();
    }

    /**
     * Merges the files of one job in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged overrides
     */
    public static JobBalancing merge(List<JsonElement> files) {
        JobBalancing merged = NONE;
        for (JsonElement file : files) {
            JobBalancing part = CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            merged = new JobBalancing(part.hungerFactor().or(merged::hungerFactor), part.baseExp().or(merged::baseExp),
                    part.jobFactor().or(merged::jobFactor), part.unlockItem().or(merged::unlockItem),
                    part.parallelStations().or(merged::parallelStations), part.stationExtras().or(merged::stationExtras),
                    part.farmCurve().or(merged::farmCurve), part.xp().or(merged::xp),
                    part.domainInputShare().or(merged::domainInputShare), part.recipeAllow().or(merged::recipeAllow),
                    part.recipeDeny().or(merged::recipeDeny), mergeActs(merged.serviceActs(), part.serviceActs()),
                    mergeGuard(merged.guard(), part.guard()), mergeDoctor(merged.doctor(), part.doctor()),
                    mergeUndertaker(merged.undertaker(), part.undertaker()), mergeEnchanter(merged.enchanter(), part.enchanter()));
        }
        return merged;
    }

    private static Optional<GuardNumbers> mergeGuard(Optional<GuardNumbers> earlier, Optional<GuardNumbers> later) {
        return later.map(now -> now.over(earlier.orElse(GuardNumbers.NONE))).or(() -> earlier);
    }

    private static Optional<DoctorNumbers> mergeDoctor(Optional<DoctorNumbers> earlier, Optional<DoctorNumbers> later) {
        return later.map(now -> now.over(earlier.orElse(DoctorNumbers.NONE))).or(() -> earlier);
    }

    private static Optional<UndertakerNumbers> mergeUndertaker(Optional<UndertakerNumbers> earlier, Optional<UndertakerNumbers> later) {
        return later.map(now -> now.over(earlier.orElse(UndertakerNumbers.NONE))).or(() -> earlier);
    }

    private static Optional<EnchanterNumbers> mergeEnchanter(Optional<EnchanterNumbers> earlier, Optional<EnchanterNumbers> later) {
        return later.map(now -> now.over(earlier.orElse(EnchanterNumbers.NONE))).or(() -> earlier);
    }

    private static Optional<Map<String, ServiceActNumbers>> mergeActs(Optional<Map<String, ServiceActNumbers>> earlier,
            Optional<Map<String, ServiceActNumbers>> later) {
        if (earlier.isEmpty() || later.isEmpty()) {
            return later.or(() -> earlier);
        }
        Map<String, ServiceActNumbers> merged = new HashMap<>(earlier.get());
        later.get().forEach((act, numbers) -> merged.merge(act, numbers, (before, now) -> now.over(before)));
        return Optional.of(Map.copyOf(merged));
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<Map<Job, JobBalancing>> {

        @Override
        protected Map<Job, JobBalancing> prepare(ResourceManager manager, ProfilerFiller profiler) {
            Map<Job, List<JsonElement>> files = new HashMap<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                Identifier jobId = FILES.fileToId(entry.getKey());
                Job job = ModJobs.REGISTRY.getValue(jobId);
                if (job == null) {
                    CivMod.LOGGER.warn("Job balancing {} names no known job", entry.getKey());
                    return;
                }
                for (Resource resource : entry.getValue()) {
                    try (Reader reader = resource.openAsReader()) {
                        files.computeIfAbsent(job, key -> new ArrayList<>()).add(JsonParser.parseReader(reader));
                    } catch (Exception e) {
                        CivMod.LOGGER.error("Failed to read job balancing {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                    }
                }
            });
            Map<Job, JobBalancing> result = new HashMap<>();
            files.forEach((job, list) -> {
                try {
                    JobBalancing merged = merge(list);
                    ServiceActs.validate(job, merged, problem -> CivMod.LOGGER.warn("Job balancing for {}: {}", job, problem));
                    result.put(job, merged);
                } catch (Exception e) {
                    CivMod.LOGGER.error("Invalid job balancing for {}, using its defaults", job, e);
                }
            });
            return result;
        }

        @Override
        protected void apply(Map<Job, JobBalancing> prepared, ResourceManager manager, ProfilerFiller profiler) {
            install(prepared);
        }
    }
}
