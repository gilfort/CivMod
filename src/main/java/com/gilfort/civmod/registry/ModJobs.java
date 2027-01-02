package com.gilfort.civmod.registry;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CategoryProfile;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.job.AdministratorDuty;
import com.gilfort.civmod.job.AlchemistProfile;
import com.gilfort.civmod.job.AnimalFarmerProfile;
import com.gilfort.civmod.job.ArcherProfile;
import com.gilfort.civmod.job.BardProfile;
import com.gilfort.civmod.job.BeekeeperProfile;
import com.gilfort.civmod.job.ComposterProfile;
import com.gilfort.civmod.job.CraftspersonProfile;
import com.gilfort.civmod.job.DomainProfile;
import com.gilfort.civmod.job.EnchanterProfile;
import com.gilfort.civmod.job.FarmingProfiles;
import com.gilfort.civmod.job.FishermanProfile;
import com.gilfort.civmod.job.InnateProfile;
import com.gilfort.civmod.job.KnightProfile;
import com.gilfort.civmod.job.LumberjackProfile;
import com.gilfort.civmod.job.MechanicProfile;
import com.gilfort.civmod.job.MinerProfile;
import com.gilfort.civmod.job.NetherminerProfile;
import com.gilfort.civmod.job.SmelterProfile;
import com.gilfort.civmod.job.SmithProfile;
import com.gilfort.civmod.job.TailorProfile;
import com.gilfort.civmod.job.VeggyFarmerProfile;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.settlement.Shrine;

import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The {@code civmod:job} registry (vault {@code Systems/Jobs.md}): static, filled at mod load and synced to clients.
 * CivMod registers its own Jobs through the addon API ({@link CivModApi}) like an addon does.
 */
public final class ModJobs {

    /** Registry key of {@code civmod:job}. */
    public static final ResourceKey<Registry<Job>> KEY = CivModApi.JOB_REGISTRY;

    /** Deferred register for jobs in the {@code civmod} namespace. */
    public static final DeferredRegister<Job> JOBS = CivModApi.jobs(CivMod.MOD_ID);

    /** The job registry. */
    public static final Registry<Job> REGISTRY = JOBS.makeRegistry(builder -> builder.sync(true));

    /** See vault {@code Jobs/Lumberjack.md}. */
    public static final DeferredHolder<Job, Job> LUMBERJACK = JOBS.register("lumberjack", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .icon(ModItems.LUMBERJACK_BLOCK).bubbleIcon(() -> Items.IRON_AXE).hungerFactor(1.0).baseExp(1).profile(LumberjackProfile::new).build());
    /** See vault {@code Jobs/Miner.md}. */
    public static final DeferredHolder<Job, Job> MINER = JOBS.register("miner", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .icon(ModItems.MINER_BLOCK).bubbleIcon(() -> Items.IRON_PICKAXE).hungerFactor(1.0).baseExp(1).profile(MinerProfile::new).build());
    /** See vault {@code Jobs/Fisherman.md}. */
    public static final DeferredHolder<Job, Job> FISHERMAN = JOBS.register("fisherman", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .icon(ModItems.FISHERMAN_BLOCK).bubbleIcon(() -> Items.COD).hungerFactor(0.5).baseExp(5).profile(FishermanProfile::new).build());
    /** See vault {@code Jobs/Guard.md}; holds a post around the clock and never sleeps; the Base Job of the Guard category. */
    public static final DeferredHolder<Job, Job> GUARD = JOBS.register("guard", () -> Job.builder(JobCategory.GUARD)
            .icon(ModItems.GUARD_POST).bubbleIcon(() -> Items.IRON_SWORD).hungerFactor(1.0).baseExp(1).profile(() -> GuardProfile.DEFAULT).build());
    /** See vault {@code Jobs/Gatherer.md}; collects what wild plants drop, bare-handed; the Base Job of the farming Specializations. */
    public static final DeferredHolder<Job, Job> GATHERER = JOBS.register("gatherer", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .icon(ModItems.GATHERER_BLOCK).bubbleIcon(() -> Items.SWEET_BERRIES).hungerFactor(1.0).baseExp(1).unlockItem(() -> Items.SWEET_BERRIES)
            .farmCurve(FarmingProfiles.PLANT_CURVE).profile(FarmingProfiles::gatherer).build());
    /** See vault {@code Jobs/Plantation Farmer.md}; a Specialization of the Gatherer, unlocked by bamboo. */
    public static final DeferredHolder<Job, Job> PLANTATION_FARMER = JOBS.register("plantation_farmer", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .parent(GATHERER).icon(() -> Items.BAMBOO).bubbleIcon(() -> Items.SUGAR_CANE).hungerFactor(1.0).baseExp(1).unlockItem(() -> Items.BAMBOO)
            .farmCurve(FarmingProfiles.PLANT_CURVE).profile(FarmingProfiles::plantationFarmer).build());
    /** See vault {@code Jobs/Veggy Farmer.md}; a Specialization of the Gatherer, unlocked by a composter; works the crops around a scarecrow. */
    public static final DeferredHolder<Job, Job> VEGGY_FARMER = JOBS.register("veggy_farmer", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .parent(GATHERER).icon(() -> Items.COMPOSTER).bubbleIcon(() -> Items.WHEAT).hungerFactor(1.0).baseExp(1).unlockItem(() -> Items.COMPOSTER)
            .farmCurve(FarmingProfiles.PLANT_CURVE).profile(VeggyFarmerProfile::new).build());
    /** See vault {@code Jobs/Adventurer.md}; the Base Job of the Mission Board. */
    public static final DeferredHolder<Job, Job> ADVENTURER = JOBS.register("adventurer", () -> Job.builder(JobCategory.MISSION)
            .icon(ModItems.MISSION_BOARD).bubbleIcon(() -> Items.MAP).hungerFactor(1.0).baseExp(10).build());
    /** See vault {@code Jobs/Treasure Hunter.md}; a Specialization of the Adventurer, unlocked by a compass. */
    public static final DeferredHolder<Job, Job> TREASURE_HUNTER = JOBS.register("treasure_hunter", () -> Job.builder(JobCategory.MISSION)
            .parent(ADVENTURER).icon(() -> Items.COMPASS).bubbleIcon(() -> Items.COMPASS).hungerFactor(1.0).baseExp(10)
            .unlockItem(() -> Items.COMPASS).build());
    /** See vault {@code Jobs/Archaeologian.md}; a Mission Specialization of the Adventurer, unlocked by a brush, which it needs to work. */
    public static final DeferredHolder<Job, Job> ARCHAEOLOGIAN = JOBS.register("archaeologian", () -> Job.builder(JobCategory.MISSION)
            .parent(ADVENTURER).icon(() -> Items.BRUSH).bubbleIcon(() -> Items.BRUSH).hungerFactor(1.0).baseExp(10).unlockItem(() -> Items.BRUSH)
            .build());
    /** See vault {@code Jobs/Cartographer.md}; a Specialization of the Adventurer, unlocked by a cartography table. */
    public static final DeferredHolder<Job, Job> CARTOGRAPHER = JOBS.register("cartographer", () -> Job.builder(JobCategory.MISSION)
            .parent(ADVENTURER).icon(() -> Items.CARTOGRAPHY_TABLE).bubbleIcon(() -> Items.FILLED_MAP).hungerFactor(1.0).baseExp(10)
            .unlockItem(() -> Items.CARTOGRAPHY_TABLE).build());
    /** See vault {@code Jobs/Bard.md}; a Service Job on the Stage: it plays for the settlement's Entertainment. */
    public static final DeferredHolder<Job, Job> BARD = JOBS.register("bard", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.STAGE_BLOCK).bubbleIcon(() -> Items.NOTE_BLOCK).displayItem(() -> Items.GOAT_HORN).hungerFactor(0.5).baseExp(10)
            .profile(BardProfile::new).build());
    /** See vault {@code Jobs/Doctor.md}; a Service Job on the Infirmary with its own loop ({@code DoctorLoop}). */
    public static final DeferredHolder<Job, Job> DOCTOR = JOBS.register("doctor", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.INFIRMARY).bubbleIcon(() -> Items.GOLDEN_APPLE).hungerFactor(0.5).baseExp(1).build());
    /** See vault {@code Jobs/Undertaker.md}; a Service Job on the Mortuary with its own loop ({@code UndertakerLoop}). */
    public static final DeferredHolder<Job, Job> UNDERTAKER = JOBS.register("undertaker", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.MORTUARY).bubbleIcon(() -> Items.BONE).displayItem(() -> Items.BONE).hungerFactor(0.5).baseExp(100).build());
    /** See vault {@code Jobs/Teacher.md}; a Service Job on the Teacher's Desk with its own loop ({@code TeacherLoop}): the children sit in its class. */
    public static final DeferredHolder<Job, Job> TEACHER = JOBS.register("teacher", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.TEACHERS_DESK).bubbleIcon(() -> Items.BOOK).displayItem(() -> Items.BOOK).hungerFactor(0.5).build());
    /**
     * See vault {@code Jobs/Researcher.md}; a Service Job on the Researcher's Desk with its own loop ({@code ResearcherLoop}): it
     * studies material, whose EXP comes from the study material files.
     */
    public static final DeferredHolder<Job, Job> RESEARCHER = JOBS.register("researcher", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.RESEARCHER_BLOCK).bubbleIcon(() -> Items.WRITABLE_BOOK).displayItem(() -> Items.WRITABLE_BOOK).hungerFactor(0.5)
            .build());
    /** See vault {@code Jobs/Administrator.md}; stays at the Center Block during its shift (loop {@code AdministratorLoop}). */
    public static final DeferredHolder<Job, Job> ADMINISTRATOR = JOBS.register("administrator", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.HUMAN_CENTER_BLOCK).bubbleIcon(() -> Items.WRITABLE_BOOK).baseExp(AdministratorDuty.EXP_PER_HOUR_AND_LEVEL).build());
    /** See vault {@code Jobs/Priest.md}; prays at the glowing Center Block (loop {@code PriestLoop}), otherwise it moves on to its next job. */
    public static final DeferredHolder<Job, Job> PRIEST = JOBS.register("priest", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.HUMAN_CENTER_BLOCK).bubbleIcon(() -> Items.BELL).hungerFactor(0.5).baseExp(Shrine.EXP_PER_LEVEL).build());

    /** See vault {@code Jobs/Tavern Host.md}; serves the food of its Pantry, the settlement's food point; a Service Job outside the Clerk tree. */
    public static final DeferredHolder<Job, Job> TAVERN_HOST = JOBS.register("tavern_host", () -> Job.builder(JobCategory.SERVICE)
            .icon(ModItems.PANTRY_BLOCK).bubbleIcon(() -> Items.BREAD).hungerFactor(0.5).baseExp(1).build());
    /** See vault {@code Jobs/Clerk.md}; the storage terminal of the settlement, the first Logistics Job. */
    public static final DeferredHolder<Job, Job> CLERK = JOBS.register("clerk", () -> Job.builder(JobCategory.LOGISTICS)
            .icon(ModItems.CLERK_BLOCK).bubbleIcon(() -> Items.EMERALD).hungerFactor(0.5).baseExp(1).build());
    /** See vault {@code Jobs/Deliveryman.md}; its places are on the Clerk JobBlock ({@link com.gilfort.civmod.settlement.JobPlaces}). */
    public static final DeferredHolder<Job, Job> DELIVERYMAN = JOBS.register("deliveryman", () -> Job.builder(JobCategory.LOGISTICS)
            .icon(() -> Items.BUNDLE).bubbleIcon(() -> Items.BUNDLE).displayItem(() -> Items.BUNDLE).hungerFactor(1.0).baseExp(1).build());
    /** See vault {@code Jobs/Craftsperson.md}; crafts requested items from its patterns, the first Producing Job. */
    public static final DeferredHolder<Job, Job> CRAFTSPERSON = JOBS.register("craftsperson", () -> Job.builder(JobCategory.PRODUCING)
            .icon(ModItems.CRAFTSPERSON_BLOCK).bubbleIcon(ModItems.HAMMER).displayItem(ModItems.HAMMER).hungerFactor(0.5).baseExp(2).jobFactor(0.3)
            .unlockItem(() -> Items.CRAFTING_TABLE).profile(CraftspersonProfile::new).build());
    /** See vault {@code Jobs/Mechanic.md}; crafts redstone recipes fast at a Crafter, the first crafting Specialization. */
    public static final DeferredHolder<Job, Job> MECHANIC = JOBS.register("mechanic", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.CRAFTER).bubbleIcon(() -> Items.REDSTONE).displayItem(() -> Items.REDSTONE).hungerFactor(0.5)
            .baseExp(2).jobFactor(1.2).unlockItem(() -> Items.CRAFTER).profile(MechanicProfile::new).build());
    /** See vault {@code Jobs/Smith.md}; crafts metal recipes and netherite upgrades at a smithing table, fast with an anvil near it. */
    public static final DeferredHolder<Job, Job> SMITH = JOBS.register("smith", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.SMITHING_TABLE).bubbleIcon(() -> Items.ANVIL).displayItem(() -> Items.IRON_INGOT).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.SMITHING_TABLE).profile(SmithProfile::new).build());
    /** See vault {@code Jobs/Fletcher.md}; crafts bows, arrows and string goods at a fletching table, fast with a target near it. */
    public static final DeferredHolder<Job, Job> FLETCHER = JOBS.register("fletcher", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.FLETCHING_TABLE).bubbleIcon(() -> Items.ARROW).displayItem(() -> Items.ARROW).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.FLETCHING_TABLE).profile(DomainProfile::fletcher).build());
    /** See vault {@code Jobs/Stonemason.md}; crafts stone recipes and cuts stone at a stonecutter, fast with a grindstone near it. */
    public static final DeferredHolder<Job, Job> STONEMASON = JOBS.register("stonemason", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.STONECUTTER).bubbleIcon(() -> Items.STONE_BRICKS).displayItem(() -> Items.STONE_BRICKS).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.STONECUTTER).profile(DomainProfile::stonemason).build());
    /** See vault {@code Jobs/Dyer.md}; makes dyes and dyes blocks at a loom, fast with a water cauldron near it. */
    public static final DeferredHolder<Job, Job> DYER = JOBS.register("dyer", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.LOOM).bubbleIcon(() -> Items.DYE.red()).displayItem(() -> Items.DYE.red()).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.LOOM).profile(DomainProfile::dyer).build());
    /** See vault {@code Jobs/Baker.md}; crafts everything that is food at a crafting table, fast with a furnace near it. */
    public static final DeferredHolder<Job, Job> BAKER = JOBS.register("baker", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.HAY_BLOCK).bubbleIcon(() -> Items.BREAD).displayItem(() -> Items.BREAD).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.HAY_BLOCK).profile(DomainProfile::baker).build());
    /** See vault {@code Jobs/Printer.md}; crafts paper, books and bookshelves at a crafting table, fast from the start (no station extra). */
    public static final DeferredHolder<Job, Job> PRINTER = JOBS.register("printer", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.LECTERN).bubbleIcon(() -> Items.BOOK).displayItem(() -> Items.BOOK).hungerFactor(0.5)
            .baseExp(2).jobFactor(1.2).unlockItem(() -> Items.LECTERN).profile(DomainProfile::printer).build());
    /** See vault {@code Jobs/Tailor.md}; sews the cloth sets and crafts everything of wool and leather at a crafting table, fast with a loom near it. */
    public static final DeferredHolder<Job, Job> TAILOR = JOBS.register("tailor", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.WOOL.white()).bubbleIcon(() -> ModClothing.piece(ClothSet.SIMPLE, ArmorType.CHESTPLATE).get())
            .displayItem(() -> ModClothing.piece(ClothSet.SIMPLE, ArmorType.CHESTPLATE).get()).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.3).unlockItem(() -> Items.WOOL.white()).profile(TailorProfile::new).build());
    /** See vault {@code Jobs/Carpenter.md}; crafts everything made of wood at a crafting table, at full speed without a station extra. */
    public static final DeferredHolder<Job, Job> CARPENTER = JOBS.register("carpenter", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.STRIPPED_OAK_LOG).bubbleIcon(() -> Items.OAK_DOOR).displayItem(() -> Items.OAK_DOOR).hungerFactor(0.5)
            .baseExp(2).jobFactor(1.2).unlockItem(() -> Items.STRIPPED_OAK_LOG).profile(DomainProfile::carpenter).build());
    /** See vault {@code Jobs/Crusher.md}; breaks stone down into gravel, sand and more at a grindstone with innate recipes only. */
    public static final DeferredHolder<Job, Job> CRUSHER = JOBS.register("crusher", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.GRINDSTONE).bubbleIcon(() -> Items.GRAVEL).displayItem(() -> Items.GRAVEL).hungerFactor(0.5)
            .baseExp(2).unlockItem(() -> Items.GRINDSTONE).profile(InnateProfile::crusher).build());
    /** See vault {@code Jobs/Concrete Mixer.md}; turns concrete powder into concrete at a water cauldron with innate recipes only. */
    public static final DeferredHolder<Job, Job> CONCRETE_MIXER = JOBS.register("concrete_mixer", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.CAULDRON).bubbleIcon(() -> Items.CONCRETE.white()).displayItem(() -> Items.CONCRETE.white())
            .hungerFactor(0.5).baseExp(2).unlockItem(() -> Items.WATER_BUCKET).profile(InnateProfile::concreteMixer).build());
    /** See vault {@code Jobs/Bottler.md}; fills buckets and bottles at water and lava cauldrons and a dragon egg with innate recipes only. */
    public static final DeferredHolder<Job, Job> BOTTLER = JOBS.register("bottler", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.CAULDRON).bubbleIcon(() -> Items.WATER_BUCKET).displayItem(() -> Items.WATER_BUCKET)
            .hungerFactor(0.5).baseExp(2).unlockItem(() -> Items.CAULDRON).profile(InnateProfile::bottler).build());
    /** See vault {@code Jobs/Brewer.md}; brews beer at a barrel with an innate recipe only, slowly (job factor 0.5). */
    public static final DeferredHolder<Job, Job> BREWER = JOBS.register("brewer", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.BARREL).bubbleIcon(ModItems.BEER).displayItem(ModItems.BEER)
            .hungerFactor(0.5).baseExp(2).jobFactor(0.5).unlockItem(() -> Items.BARREL).profile(InnateProfile::brewer).build());
    /** See vault {@code Jobs/Alchemist.md}; brews the recipes of the brewing recipe type at a brewing stand. */
    public static final DeferredHolder<Job, Job> ALCHEMIST = JOBS.register("alchemist", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.BREWING_STAND).bubbleIcon(() -> Items.POTION).displayItem(() -> Items.POTION)
            .hungerFactor(0.5).baseExp(2).jobFactor(0.5).unlockItem(() -> Items.BREWING_STAND).profile(AlchemistProfile::new).build());
    /** See vault {@code Jobs/Sifter.md}; sifts sand and gravel with a shovel at a hopper, drawing finds from a pool by skill level. */
    public static final DeferredHolder<Job, Job> SIFTER = JOBS.register("sifter", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.HOPPER).bubbleIcon(() -> Items.SAND).displayItem(() -> Items.SAND).hungerFactor(0.5)
            .baseExp(2).unlockItem(() -> Items.HOPPER).profile(InnateProfile::sifter).build());
    /** See vault {@code Jobs/Composter.md}; turns anything compostable into bone meal at a composter with a hoe, by points. */
    public static final DeferredHolder<Job, Job> COMPOSTER = JOBS.register("composter", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.COMPOSTER).bubbleIcon(() -> Items.BONE_MEAL).displayItem(() -> Items.BONE_MEAL).hungerFactor(0.5)
            .baseExp(2).unlockItem(() -> Items.COMPOSTER).profile(ComposterProfile::new).build());
    /** See vault {@code Jobs/Florist.md}; multiplies flowers with bone meal at a flower pot, with a drawn result that is never sure. */
    public static final DeferredHolder<Job, Job> FLORIST = JOBS.register("florist", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.FLOWER_POT).bubbleIcon(() -> Items.POPPY).displayItem(() -> Items.POPPY).hungerFactor(0.5)
            .baseExp(2).jobFactor(0.5).unlockItem(() -> Items.FLOWER_POT).profile(InnateProfile::florist).build());
    /** See vault {@code Jobs/Enchanter.md}; makes enchanted books from plain books and XP items at an enchanting table with bookshelves around it. */
    public static final DeferredHolder<Job, Job> ENCHANTER = JOBS.register("enchanter", () -> Job.builder(JobCategory.PRODUCING)
            .parent(CRAFTSPERSON).icon(() -> Items.ENCHANTING_TABLE).bubbleIcon(() -> Items.ENCHANTED_BOOK).displayItem(() -> Items.ENCHANTED_BOOK)
            .hungerFactor(0.5).baseExp(2).jobFactor(0.3).unlockItem(() -> Items.BOOKSHELF).profile(EnchanterProfile::new).build());
    /** See vault {@code Jobs/Smelter.md}; smelts requested items at furnaces, several in parallel, burning fuel. */
    public static final DeferredHolder<Job, Job> SMELTER = JOBS.register("smelter", () -> Job.builder(JobCategory.PRODUCING)
            .icon(ModItems.SMELTER_BLOCK).bubbleIcon(() -> Items.IRON_INGOT).displayItem(() -> Items.COAL).hungerFactor(0.5).baseExp(1)
            .jobFactor(1.0).unlockItem(() -> Items.FURNACE).profile(SmelterProfile::smelter).build());
    /** See vault {@code Jobs/Animal Farmer.md}; a Specialization of the Gatherer, unlocked by a hay bale. */
    public static final DeferredHolder<Job, Job> ANIMAL_FARMER = JOBS.register("animal_farmer", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .parent(GATHERER).icon(() -> Items.HAY_BLOCK).bubbleIcon(() -> Items.LEATHER).hungerFactor(1.0).baseExp(1).jobFactor(1.0)
            .unlockItem(() -> Items.HAY_BLOCK).farmCurve(FarmingProfiles.ANIMAL_CURVE).profile(AnimalFarmerProfile::new).build());
    /** See vault {@code Jobs/Beekeeper.md}; a Specialization of the Gatherer, unlocked by a beehive. */
    public static final DeferredHolder<Job, Job> BEEKEEPER = JOBS.register("beekeeper", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .parent(GATHERER).icon(() -> Items.BEEHIVE).bubbleIcon(() -> Items.HONEYCOMB).hungerFactor(1.0).baseExp(1)
            .unlockItem(() -> Items.BEEHIVE).farmCurve(FarmingProfiles.HIVE_CURVE).profile(BeekeeperProfile::new).build());
    /** See vault {@code Jobs/Netherminer.md}; a Specialization of the Miner, unlocked by obsidian; gone through a nether portal for the day. */
    public static final DeferredHolder<Job, Job> NETHERMINER = JOBS.register("netherminer", () -> Job.builder(JobCategory.RESOURCE_COLLECTION)
            .parent(MINER).icon(() -> Items.OBSIDIAN).bubbleIcon(() -> Items.NETHERRACK).hungerFactor(1.0).baseExp(1).unlockItem(() -> Items.OBSIDIAN)
            .profile(NetherminerProfile::new).build());
    /** See vault {@code Jobs/Cook.md}; cooks food at smokers, several in parallel, burning fuel; a Specialization of the Smelter. */
    public static final DeferredHolder<Job, Job> COOK = JOBS.register("cook", () -> Job.builder(JobCategory.PRODUCING)
            .parent(SMELTER).icon(() -> Items.SMOKER).bubbleIcon(() -> Items.COOKED_BEEF).displayItem(() -> Items.COOKED_BEEF).hungerFactor(0.5)
            .baseExp(1).jobFactor(1.0).unlockItem(() -> Items.SMOKER).profile(SmelterProfile::cook).build());
    /** See vault {@code Jobs/Founder.md}; smelts ores and metal at blast furnaces, several in parallel, burning fuel; a Specialization of the Smelter. */
    public static final DeferredHolder<Job, Job> FOUNDER = JOBS.register("founder", () -> Job.builder(JobCategory.PRODUCING)
            .parent(SMELTER).icon(() -> Items.BLAST_FURNACE).bubbleIcon(() -> Items.IRON_INGOT).displayItem(() -> Items.RAW_IRON).hungerFactor(0.5)
            .baseExp(1).jobFactor(1.0).unlockItem(() -> Items.BLAST_FURNACE).profile(SmelterProfile::founder).build());
    /** See vault {@code Jobs/Knight.md}; a Specialization of the Guard, unlocked by a shield. */
    public static final DeferredHolder<Job, Job> KNIGHT = JOBS.register("knight", () -> Job.builder(JobCategory.GUARD)
            .parent(GUARD).icon(() -> Items.SHIELD).bubbleIcon(() -> Items.SHIELD).hungerFactor(1.0).baseExp(1)
            .unlockItem(() -> Items.SHIELD).profile(KnightProfile::new).build());
    /** See vault {@code Jobs/Archer.md}; a Specialization of the Guard, unlocked by a bow. */
    public static final DeferredHolder<Job, Job> ARCHER = JOBS.register("archer", () -> Job.builder(JobCategory.GUARD)
            .parent(GUARD).icon(() -> Items.BOW).bubbleIcon(() -> Items.BOW).hungerFactor(1.0).baseExp(1)
            .unlockItem(() -> Items.BOW).profile(ArcherProfile::new).build());

    private ModJobs() {
    }

    /**
     * @param savedId the id of a Job as a text keeps it
     * @return the Job's name with its indefinite article ("an Adventurer"), or the id itself if no such Job is registered
     */
    public static Component indefiniteName(String savedId) {
        return Optional.ofNullable(Identifier.tryParse(savedId)).flatMap(REGISTRY::getOptional).<Component>map(Job::indefiniteName)
                .orElseGet(() -> Component.literal(savedId));
    }

    /**
     * Attaches the job register (and the registry itself) to the mod event bus.
     *
     * @param modEventBus the mod-specific event bus
     */
    public static void register(IEventBus modEventBus) {
        JOBS.register(modEventBus);
        modEventBus.addListener(ModJobs::checkProfiles);
    }

    /** Creates every Job's profile once, so a profile of the wrong Job Category fails at start-up, not in play. */
    private static void checkProfiles(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> REGISTRY.forEach(job -> job.profile(CategoryProfile.class)));
    }
}
