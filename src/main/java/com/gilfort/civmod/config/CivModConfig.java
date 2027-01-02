package com.gilfort.civmod.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Synced configuration of CivMod ({@code config/civmod-synced.toml}; a file of the same name in a world's
 * {@code syncedconfig/} folder overrides it for that world). The server sends it to the clients.
 */
public final class CivModConfig {

    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    /** Number of settlers arriving at a newly founded settlement. */
    public static final ModConfigSpec.IntValue STARTING_SETTLERS = BUILDER
            .comment("Number of settlers arriving at a newly founded settlement.",
                    "Homeless settlers that already joined count towards this number.")
            .defineInRange("startingSettlers", 4, 0, 32);

    /** Most Settlers a settlement can have; 0 = unlimited. */
    public static final ModConfigSpec.IntValue MAX_SETTLERS_PER_SETTLEMENT = BUILDER
            .comment("Most Settlers a settlement can have (running Villager conversions count); 0 = unlimited.",
                    "Every Settler costs server tick time.")
            .defineInRange("maxSettlersPerSettlement", 0, 0, 1024);

    /** Switches births off; a child already born grows up as before. */
    public static final ModConfigSpec.BooleanValue BIRTHS = BUILDER
            .comment("If false, couples have no children. Children that are already born grow up as usual.")
            .define("births", true);

    /** Most Pantries with guest beds that count as an inn in one settlement. */
    public static final ModConfigSpec.IntValue MAX_INNS_PER_SETTLEMENT = BUILDER
            .comment("Most Pantries with guest beds that count as an inn in one settlement; further ones draw no visitors.",
                    "Visitors come to the inns only, at most as many as there are free guest beds.")
            .defineInRange("maxInnsPerSettlement", 1, 1, 64);

    /** Limits founding to one settlement per player per in-game day. */
    public static final ModConfigSpec.BooleanValue LIMIT_FOUNDING_PER_DAY = BUILDER
            .comment("If true, each player can found at most one settlement per in-game day.",
                    "Mitigates founding and dissolving settlements to farm starting settlers.")
            .define("limitFoundingPerDay", false);

    /** How far a Settlement Lantern widens the border. */
    public static final ModConfigSpec.IntValue LANTERN_JOIN_RADIUS = BUILDER
            .comment("How far a connected Settlement Lantern widens the settlement border, in blocks. Three times this is its exclusion zone.",
                    "A changed value counts for the connections once a JobBlock or lantern is placed or removed.")
            .defineInRange("lanternJoinRadius", 7, 1, 48);

    /** How far a Settlement Lantern stops monster spawns. */
    public static final ModConfigSpec.IntValue LANTERN_SPAWN_PROTECTION_RADIUS = BUILDER
            .comment("Within this many blocks (horizontally, over the full height) of a connected Settlement Lantern no monster spawns",
                    "naturally, patrols and phantoms included. 0 turns the protection off.")
            .defineInRange("lanternSpawnProtectionRadius", 10, 0, 48);

    /** Break chance per real minute (and increase per minute without break), in percent. */
    public static final ModConfigSpec.IntValue BREAK_CHANCE_PERCENT = BUILDER
            .comment("Fatigue: break chance per real minute of work in percent; grows by this value every minute without break.")
            .defineInRange("breakChancePercent", 15, 0, 100);

    /** Real minutes without break after a break. */
    public static final ModConfigSpec.IntValue BREAK_FREE_MINUTES = BUILDER
            .comment("Fatigue: real minutes of uninterrupted work after a break.")
            .defineInRange("breakFreeMinutes", 5, 0, 60);

    /** Minimum break duration in real seconds. */
    public static final ModConfigSpec.IntValue BREAK_MIN_SECONDS = BUILDER
            .comment("Fatigue: minimum break duration in real seconds.")
            .defineInRange("breakMinSeconds", 20, 0, 600);

    /** Maximum break duration in real seconds. */
    public static final ModConfigSpec.IntValue BREAK_MAX_SECONDS = BUILDER
            .comment("Fatigue: maximum break duration in real seconds.")
            .defineInRange("breakMaxSeconds", 45, 0, 600);

    /** Tool durability used per produced resource. */
    public static final ModConfigSpec.DoubleValue TOOL_WEAR_MULTIPLIER = BUILDER
            .comment("Tool durability used per produced resource (1.0 = one point per resource).")
            .defineInRange("toolWearMultiplier", 1.0, 0.0, 10.0);

    /** Seconds without movement progress after which a settler teleports to its target. */
    public static final ModConfigSpec.IntValue ANTI_STUCK_SECONDS = BUILDER
            .comment("A settler that makes no progress towards its target for this many seconds teleports there.")
            .defineInRange("antiStuckSeconds", 60, 5, 600);

    /** Food points lost per awake day (06:00–20:00) without work. */
    public static final ModConfigSpec.DoubleValue HUNGER_BASE_PER_DAY = BUILDER
            .comment("Food points a settler loses per awake day (06:00-20:00), independent of work.")
            .defineInRange("hungerBasePerDay", 8.0, 0.0, 100.0);

    /** Additional food points lost per real minute of actual work (× job factor). */
    public static final ModConfigSpec.DoubleValue HUNGER_PER_WORK_MINUTE = BUILDER
            .comment("Additional food points a settler loses per real minute of actual work (multiplied by the job factor).")
            .defineInRange("hungerPerWorkMinute", 0.6, 0.0, 20.0);

    /** Lowest appetite a settler can roll. */
    public static final ModConfigSpec.DoubleValue APPETITE_MIN = BUILDER
            .comment("Lowest appetite multiplier a new settler can roll.")
            .defineInRange("appetiteMin", 0.8, 0.1, 1.0);

    /** Highest appetite a settler can roll. */
    public static final ModConfigSpec.DoubleValue APPETITE_MAX = BUILDER
            .comment("Highest appetite multiplier a new settler can roll.")
            .defineInRange("appetiteMax", 1.25, 1.0, 10.0);

    /** Nutrition a settler wants to carry as provisions. */
    public static final ModConfigSpec.IntValue PROVISION_NUTRITION = BUILDER
            .comment("Settlers carrying less food than this (nutrition) fetch provisions from a Clerk (food point) in the morning.")
            .defineInRange("provisionNutrition", 6, 0, 100);

    /** Seconds a meal takes before the nutrition of the food is added. */
    public static final ModConfigSpec.DoubleValue EATING_BASE_SECONDS = BUILDER
            .comment("Eating time: seconds every food item takes, whatever its size.")
            .defineInRange("eatingBaseSeconds", 2.0, 0.0, 60.0);

    /** Seconds a meal takes per nutrition point of the food. */
    public static final ModConfigSpec.DoubleValue EATING_SECONDS_PER_NUTRITION = BUILDER
            .comment("Eating time: extra seconds per nutrition point of the food item.")
            .defineInRange("eatingSecondsPerNutrition", 0.5, 0.0, 10.0);

    /** Longest time one item takes. */
    public static final ModConfigSpec.DoubleValue EATING_MAX_SECONDS = BUILDER
            .comment("Eating time: the most seconds one food item takes.")
            .defineInRange("eatingMaxSeconds", 8.0, 0.0, 120.0);

    /** Food points regained by a day of foraging. */
    public static final ModConfigSpec.IntValue FORAGING_FOOD = BUILDER
            .comment("Food points a settler regains by foraging for a day when no food is available.")
            .defineInRange("foragingFood", 5, 0, 20);

    /** Maximum number of in-game days caught up for unloaded settlers. */
    public static final ModConfigSpec.IntValue CATCH_UP_MAX_DAYS = BUILDER
            .comment("Unloaded settlers catch up at most this many in-game days of missed work.")
            .defineInRange("catchUpMaxDays", 10, 0, 100);

    /** Multiplier on the output caught up while unloaded. */
    public static final ModConfigSpec.DoubleValue CATCH_UP_MULTIPLIER = BUILDER
            .comment("Multiplier on the output settlers produce while unloaded (1.0 = as if the player was there).")
            .defineInRange("catchUpMultiplier", 1.0, 0.0, 10.0);

    /** Largest distance between a settler's sleeping place and a hearth for the Fire need. */
    public static final ModConfigSpec.IntValue HEARTH_RANGE = BUILDER
            .comment("Fire need: largest distance in blocks between a settler's sleeping place and a hearth.",
                    "A settler whose bed is further away sleeps at the camp instead.")
            .defineInRange("hearthRange", 24, 1, 256);

    /** How many days the window of the Food variety need reaches back, today included. */
    public static final ModConfigSpec.IntValue FOOD_VARIETY_DAYS = BUILDER
            .comment("Food variety need for 3 different foods (tiers 2 and 3): how many in-game days the window reaches back, today included.",
                    "It always covers at least the last 6 food items eaten.")
            .defineInRange("foodVarietyDays", 3, 1, 14);

    /** How many days the window of the Food variety need for 5 foods (tier 4) reaches back, today included. */
    public static final ModConfigSpec.IntValue FOOD_VARIETY_DAYS_5 = BUILDER
            .comment("Food variety need for 5 different foods (tier 4): how many in-game days the window reaches back, today included.",
                    "It always covers at least the last 10 food items eaten.")
            .defineInRange("foodVarietyDays5", 5, 1, 14);

    /** How many days the window of the Food variety need for 10 foods (tier 5) reaches back, today included. */
    public static final ModConfigSpec.IntValue FOOD_VARIETY_DAYS_10 = BUILDER
            .comment("Food variety need for 10 different foods (tier 5): how many in-game days the window reaches back, today included.",
                    "It always covers at least the last 20 food items eaten.")
            .defineInRange("foodVarietyDays10", 7, 1, 14);

    /** Share of a worn clothing piece's durability that one ordinary day uses. */
    public static final ModConfigSpec.DoubleValue CLOTHING_WEAR_PERCENT = BUILDER
            .comment("Clothing: percent of its durability a worn piece loses on an ordinary day.")
            .defineInRange("clothingWearPercent", 2.0, 0.0, 100.0);

    /** Share of a worn clothing piece's durability that one day on a mission uses. */
    public static final ModConfigSpec.DoubleValue CLOTHING_MISSION_WEAR_PERCENT = BUILDER
            .comment("Clothing: percent of its durability a worn piece loses on a day the settler spends on a mission.")
            .defineInRange("clothingMissionWearPercent", 5.0, 0.0, 100.0);

    /** Logs a Lumberjack needs in its scan area to work at all. */
    public static final ModConfigSpec.IntValue LUMBERJACK_MINIMUM_LOGS = BUILDER
            .comment("Lumberjack: logs needed in the scan area to work at all; below this the job is blocked.")
            .defineInRange("lumberjackMinimumLogs", 4, 1, 4096);

    /** Chance of a hit for each hour a Netherminer is behind the portal. */
    public static final ModConfigSpec.IntValue NETHERMINER_HIT_CHANCE_PERCENT = BUILDER
            .comment("Netherminer: chance in percent to be hurt for each full hour behind the portal.")
            .defineInRange("netherminerHitChancePercent", 15, 0, 100);

    /** Least damage of a Netherminer's hit. */
    public static final ModConfigSpec.IntValue NETHERMINER_DAMAGE_MIN = BUILDER
            .comment("Netherminer: least damage of a hit behind the portal, in half hearts, before armor. It never kills.")
            .defineInRange("netherminerDamageMin", 2, 1, 20);

    /** Most damage of a Netherminer's hit. */
    public static final ModConfigSpec.IntValue NETHERMINER_DAMAGE_MAX = BUILDER
            .comment("Netherminer: most damage of a hit behind the portal, in half hearts, before armor.",
                    "A value below netherminerDamageMin counts as netherminerDamageMin.")
            .defineInRange("netherminerDamageMax", 4, 1, 20);

    /** Logs a Lumberjack needs in its scan area for full speed. */
    public static final ModConfigSpec.IntValue LUMBERJACK_FULL_LOGS = BUILDER
            .comment("Lumberjack: logs in the scan area for full speed; below this the speed is found logs / this value.")
            .defineInRange("lumberjackFullLogs", 20, 1, 4096);

    /** Switches the meeting check (greetings and conversations) off. */
    public static final ModConfigSpec.BooleanValue SOCIAL_LIFE = BUILDER
            .comment("If false, settlers and visitors neither greet nor talk: the meeting check in their decision step does not run.",
                    "Cuts the cost of the check on large servers.")
            .define("socialLife", true);

    /** Switches the block protection against mob explosions inside a settlement border. */
    public static final ModConfigSpec.BooleanValue MOB_EXPLOSION_PROTECTION = BUILDER
            .comment("If true, explosions caused by mobs (creeper, ghast, wither) break no blocks and light no fires inside a settlement border.",
                    "The mob may stand outside the border. Entities still take damage; explosions caused by players stay unchanged.")
            .define("mobExplosionProtection", true);

    /** Lets damage from players hurt settlers. */
    public static final ModConfigSpec.BooleanValue SETTLERS_HURT_BY_PLAYERS = BUILDER
            .comment("If true, damage from players hurts settlers (a missed swing, a modded weapon).",
                    "Damage from mobs always goes through; fall, suffocation and lava never do.")
            .define("settlersHurtByPlayers", false);

    /** Seconds a Delivery Slip rests after each visit of a Deliveryman. */
    public static final ModConfigSpec.IntValue SLIP_COOLDOWN_SECONDS = BUILDER
            .comment("Delivery Slips: seconds a slip rests after each visit of a Deliveryman.",
                    "Three empty visits in a row double it, three more double it again (4 times the value is the cap).",
                    "A visit that moves items sets it back to this value.")
            .defineInRange("slipCooldownSeconds", 30, 1, 3600);

    /** The name culture of settler names. */
    public static final ModConfigSpec.ConfigValue<String> SETTLER_NAME_CULTURE = BUILDER
            .comment("The name culture settlers draw their first names from, for example \"en\".",
                    "A race without a name list for it falls back to \"en\". The name is rolled once when a settler arrives.")
            .define("settlerNameCulture", "en", value -> value instanceof String culture && culture.matches("[a-z][a-z0-9_]*"));

    /** How many days pass on average between two days on which a settler has a story aspect to share. */
    public static final ModConfigSpec.IntValue SETTLER_STORY_SHARE_ONE_IN = BUILDER
            .comment("A settler has a story aspect to share (a speech bubble with a book and quill) on 1 day in this many.",
                    "1 means every day. Each settler rolls once a day, at waking time; an unused chance is lost at bedtime.")
            .defineInRange("settlerStoryShareOneIn", 3, 1, 100);

    /** Gives a player the Settler's Handbook with the first JobBlock they craft. */
    public static final ModConfigSpec.BooleanValue FREE_HANDBOOK = BUILDER
            .comment("If true, a player gets The Settler's Handbook with the first JobBlock they craft, once per player.",
                    "Needs the Modonomicon mod. With false, a book and the Scroll of Assignment still craft it.")
            .define("freeHandbook", true);

    /** Time the map search of the Cartographer takes per tick. */
    public static final ModConfigSpec.IntValue MAP_SEARCH_BUDGET_MILLIS = BUILDER
            .comment("Cartographer: milliseconds per server tick the map search may take. One search runs at a time on the server.",
                    "A longer budget brings the settlers home sooner and costs more tick time.")
            .defineInRange("mapSearchBudgetMillis", 2, 1, 50);

    /** Biome samples one mission day of a map search is worth. */
    public static final ModConfigSpec.IntValue MAP_SEARCH_BIOME_SAMPLES_PER_DAY = BUILDER
            .comment("Cartographer: biome samples one mission day is worth, one every 64 blocks ring by ring from the Mission Board.",
                    "A skilled Cartographer gets more, twice as many at level 100.")
            .defineInRange("mapSearchBiomeSamplesPerDay", 10_000, 100, 1_000_000);

    /** Structure candidates one mission day of a map search is worth. */
    public static final ModConfigSpec.IntValue MAP_SEARCH_STRUCTURE_CANDIDATES_PER_DAY = BUILDER
            .comment("Cartographer: places where a structure could be that one mission day is worth, ring by ring from the Mission Board.",
                    "A skilled Cartographer gets more, twice as many at level 100.")
            .defineInRange("mapSearchStructureCandidatesPerDay", 200, 1, 1_000_000);

    /** How far a biome on a map has to be from the ones reported before for the same target. */
    public static final ModConfigSpec.IntValue MAP_SEARCH_BIOME_REPEAT_DISTANCE = BUILDER
            .comment("Cartographer: blocks a biome has to be from every place of the same target the settlement already has a map to.",
                    "Four times as far in a Large Biomes world. Structures only need to be another one.")
            .defineInRange("mapSearchBiomeRepeatDistance", 500, 0, 100_000);

    /** The built config spec, registered in the mod constructor. */
    public static final ModConfigSpec SPEC = BUILDER.build();

    private static final long TICKS_PER_SECOND = 20L;

    private CivModConfig() {
    }

    /**
     * @return the ticks without progress after which a settler or visitor is put next to its target ({@link #ANTI_STUCK_SECONDS})
     */
    public static long antiStuckTicks() {
        return ANTI_STUCK_SECONDS.get() * TICKS_PER_SECOND;
    }
}
