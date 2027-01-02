package com.gilfort.civmod.api;

import org.jetbrains.annotations.ApiStatus;

import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * CivMod's built-in Jobs, for addons that attach Specializations to them ({@link Job.Builder#parent}) or name them in
 * data. Mission Jobs are Specializations of the {@link #ADVENTURER}, unlocked on the Mission Board by
 * their unlock item ({@link Job.Builder#unlockItem}) in a Station Types slot.
 */
@ApiStatus.Experimental
public final class CivModJobs {

    /** Resource Collection: fells trees. */
    public static final DeferredHolder<Job, Job> LUMBERJACK = job("lumberjack");
    /** Resource Collection: mines stone and ore. */
    public static final DeferredHolder<Job, Job> MINER = job("miner");
    /** Resource Collection: fishes. */
    public static final DeferredHolder<Job, Job> FISHERMAN = job("fisherman");
    /** Resource Collection: collects what wild plants drop, bare-handed; Base Job of the farming Specializations. */
    public static final DeferredHolder<Job, Job> GATHERER = job("gatherer");
    /** Resource Collection: collects plantation plants with an axe; a Specialization of the Gatherer. */
    public static final DeferredHolder<Job, Job> PLANTATION_FARMER = job("plantation_farmer");
    /** Guard: holds a post at the Guard Post around the clock. */
    public static final DeferredHolder<Job, Job> GUARD = job("guard");
    /** Mission: the Base Job of the Mission Board and parent of every Mission Job. */
    public static final DeferredHolder<Job, Job> ADVENTURER = job("adventurer");
    /** Mission: Specialization of the Adventurer for the dangerous structures; unlocked by a compass. */
    public static final DeferredHolder<Job, Job> TREASURE_HUNTER = job("treasure_hunter");
    /** Mission: Specialization of the Adventurer, brings archaeology finds; unlocked by a brush. */
    public static final DeferredHolder<Job, Job> ARCHAEOLOGIAN = job("archaeologian");
    /** Mission: Specialization of the Adventurer, brings maps to searched places; unlocked by a cartography table. */
    public static final DeferredHolder<Job, Job> CARTOGRAPHER = job("cartographer");
    /** Service: serves the food of a Pantry, the settlement's food point. */
    public static final DeferredHolder<Job, Job> TAVERN_HOST = job("tavern_host");
    /** Service: works at the Infirmary, the settlement's sickbay. */
    public static final DeferredHolder<Job, Job> DOCTOR = job("doctor");
    /** Service: works at the Mortuary, where the settlement's dead are brought. */
    public static final DeferredHolder<Job, Job> UNDERTAKER = job("undertaker");
    /** Service: teaches the children of the settlement at the Teacher's Desk. */
    public static final DeferredHolder<Job, Job> TEACHER = job("teacher");
    /** Service: studies at the Researcher's Desk and advances the settler's job improvements. */
    public static final DeferredHolder<Job, Job> RESEARCHER = job("researcher");
    /** Logistics (internal): the storage terminal of a settlement. */
    public static final DeferredHolder<Job, Job> CLERK = job("clerk");
    /** Logistics (internal): carries items between JobBlocks; works on the Clerk JobBlock. */
    public static final DeferredHolder<Job, Job> DELIVERYMAN = job("deliveryman");
    /** Producing: crafts requested items from its patterns. */
    public static final DeferredHolder<Job, Job> CRAFTSPERSON = job("craftsperson");
    /** Producing: Specialization of the Craftsperson, crafts redstone recipes fast; unlocked by a Crafter. */
    public static final DeferredHolder<Job, Job> MECHANIC = job("mechanic");
    /** Producing: smelts requested items at furnaces, several in parallel, burning fuel. */
    public static final DeferredHolder<Job, Job> SMELTER = job("smelter");
    /** Producing: Specialization of the Craftsperson, crafts metal recipes and netherite upgrades; unlocked by a smithing table. */
    public static final DeferredHolder<Job, Job> SMITH = job("smith");
    /** Resource Collection: collects the loot of farm animals and eggs with an axe, without killing; a Specialization of the Gatherer. */
    public static final DeferredHolder<Job, Job> ANIMAL_FARMER = job("animal_farmer");
    /** Resource Collection: collects honeycomb from hives with honey with shears; a Specialization of the Gatherer. */
    public static final DeferredHolder<Job, Job> BEEKEEPER = job("beekeeper");
    /** Resource Collection: Specialization of the Miner, gone through a nether portal for the day; unlocked by obsidian. */
    public static final DeferredHolder<Job, Job> NETHERMINER = job("netherminer");
    /** Producing: Specialization of the Craftsperson, crafts bows, arrows and string goods; unlocked by a fletching table. */
    public static final DeferredHolder<Job, Job> FLETCHER = job("fletcher");
    /** Producing: Specialization of the Craftsperson, cuts stone and crafts stone recipes; unlocked by a stonecutter. */
    public static final DeferredHolder<Job, Job> STONEMASON = job("stonemason");
    /** Producing: Specialization of the Craftsperson, makes dyes and dyes blocks, bleaches wool; unlocked by a loom. */
    public static final DeferredHolder<Job, Job> DYER = job("dyer");
    /** Producing: Specialization of the Craftsperson, crafts everything that is food at a crafting table; unlocked by a hay bale. */
    public static final DeferredHolder<Job, Job> BAKER = job("baker");
    /** Producing: Specialization of the Craftsperson, crafts paper, books and bookshelves at a crafting table; unlocked by a lectern. */
    public static final DeferredHolder<Job, Job> PRINTER = job("printer");
    /** Producing: Specialization of the Craftsperson, sews the cloth sets and crafts everything of wool and leather at a crafting table; unlocked by white wool. */
    public static final DeferredHolder<Job, Job> TAILOR = job("tailor");
    /** Producing: Specialization of the Craftsperson, crafts everything made of wood at a crafting table; unlocked by a stripped oak log. */
    public static final DeferredHolder<Job, Job> CARPENTER = job("carpenter");
    /** Producing: Specialization of the Craftsperson, breaks stone down into gravel, sand and more at a grindstone; unlocked by a grindstone. */
    public static final DeferredHolder<Job, Job> CRUSHER = job("crusher");
    /** Producing: Specialization of the Craftsperson, turns concrete powder into concrete at a water cauldron; unlocked by a water bucket. */
    public static final DeferredHolder<Job, Job> CONCRETE_MIXER = job("concrete_mixer");
    /** Producing: Specialization of the Craftsperson, fills buckets and bottles at cauldrons and a dragon egg; unlocked by a cauldron. */
    public static final DeferredHolder<Job, Job> BOTTLER = job("bottler");
    /** Producing: Specialization of the Craftsperson, brews beer at a barrel; unlocked by a barrel. */
    public static final DeferredHolder<Job, Job> BREWER = job("brewer");
    /** Producing: Specialization of the Craftsperson, brews potions at a brewing stand; unlocked by a brewing stand. */
    public static final DeferredHolder<Job, Job> ALCHEMIST = job("alchemist");
    /** Producing: Specialization of the Craftsperson, sifts sand and gravel for small finds; unlocked by a hopper. */
    public static final DeferredHolder<Job, Job> SIFTER = job("sifter");
    /** Producing: Specialization of the Craftsperson, turns anything compostable into bone meal at a composter; unlocked by a composter. */
    public static final DeferredHolder<Job, Job> COMPOSTER = job("composter");
    /** Producing: Specialization of the Craftsperson, multiplies flowers with bone meal at a flower pot; unlocked by a flower pot. */
    public static final DeferredHolder<Job, Job> FLORIST = job("florist");
    /** Producing: Specialization of the Craftsperson, makes enchanted books from plain books and XP items at an enchanting table; unlocked by a bookshelf. */
    public static final DeferredHolder<Job, Job> ENCHANTER = job("enchanter");
    /** Producing: Specialization of the Smelter, cooks food at smokers; unlocked by a smoker. */
    public static final DeferredHolder<Job, Job> COOK = job("cook");
    /** Producing: Specialization of the Smelter, smelts ores and metal at blast furnaces; unlocked by a blast furnace. */
    public static final DeferredHolder<Job, Job> FOUNDER = job("founder");
    /** Guard: Specialization of the Guard with a shield; unlocked by a shield. */
    public static final DeferredHolder<Job, Job> KNIGHT = job("knight");
    /** Guard: Specialization of the Guard with a bow; unlocked by a bow. */
    public static final DeferredHolder<Job, Job> ARCHER = job("archer");

    private CivModJobs() {
    }

    private static DeferredHolder<Job, Job> job(String path) {
        return DeferredHolder.create(CivModApi.JOB_REGISTRY, Identifier.fromNamespaceAndPath(CivModApi.MOD_ID, path));
    }
}
