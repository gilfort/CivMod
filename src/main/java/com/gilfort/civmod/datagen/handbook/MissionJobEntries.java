package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.mission.MapTarget;
import com.gilfort.civmod.mission.MissionRules;
import com.google.gson.JsonObject;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.world.item.Items;

/**
 * The Jobs map entries of the Mission Specializations, right of the Adventurer on whose node they hang (area of
 * {@link CollectingAndServiceJobEntries}).
 */
final class MissionJobEntries {

    private MissionJobEntries() {
    }

    /**
     * @param jobs the Jobs map
     * @param adventurer the node of their Base Job
     */
    static void add(JobsChapter jobs, BookEntryModel adventurer) {
        jobs.node("treasure_hunter", "Treasure Hunter", Items.COMPASS, treasureHunter())
                .withLocation(7, -2).withParent(adventurer);
        jobs.node("archaeologian", "Archaeologian", Items.BRUSH, archaeologian())
                .withLocation(7, -1).withParent(adventurer);
        jobs.node("cartographer", "Cartographer", Items.CARTOGRAPHY_TABLE, cartographer())
                .withLocation(7, 0).withParent(adventurer);
    }

    private static HandbookPage[] treasureHunter() {
        MissionNumbers stronghold = mission("stronghold");
        MissionNumbers trialChambers = mission("trial_chambers");
        MissionNumbers ancientCity = mission("ancient_city");
        MissionNumbers fortress = mission("nether_fortress");
        MissionNumbers bastion = mission("bastion");
        MissionNumbers endCity = mission("end_city");
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Treasure Hunter", """
                        Raids dangerous places for rare loot. Put a compass into a Station Types slot of a Mission Board.

                        The board then offers its missions too, as many as the block level. Gear, provisions, Totem and
                        risk work as for the Adventurer.
                        """),
                new HandbookPage.Text("missions", "Where it goes", HandbookChapter.text("""
                        Stronghold: skill %d, %d days, %d loot rolls.

                        Trial Chambers: skill %d, %d days, %d loot rolls, each what a vault there holds.

                        Ancient City: skill %d, %d days, %d loot rolls.
                        """,
                        stronghold.level(), stronghold.days(), stronghold.rolls(),
                        trialChambers.level(), trialChambers.days(), trialChambers.rolls(),
                        ancientCity.level(), ancientCity.days(), ancientCity.rolls())),
                new HandbookPage.Text("dimensions", "Nether and End", HandbookChapter.text("""
                        Use a Nether or End Upgrade on a Mission Board. It stays on the block and shows from the next day on.

                        Nether Fortress: skill %d, %d days, %d rolls.

                        Bastion: skill %d, %d days, %d rolls.

                        End City (End Upgrade): skill %d, %d days, %d rolls.
                        """,
                        fortress.level(), fortress.days(), fortress.rolls(),
                        bastion.level(), bastion.days(), bastion.rolls(),
                        endCity.level(), endCity.days(), endCity.rolls())),
                new HandbookPage.Recipes("upgrades", CivMod.id("nether_upgrade"), CivMod.id("end_upgrade"))
        };
    }

    private static HandbookPage[] archaeologian() {
        MissionNumbers desertWell = mission("desert_well");
        MissionNumbers warmRuin = mission("warm_ocean_ruin");
        MissionNumbers coldRuin = mission("cold_ocean_ruin");
        MissionNumbers pyramid = mission("desert_pyramid_dig");
        MissionNumbers trailRuins = mission("trail_ruins");
        return new HandbookPage[] {
                new HandbookPage.Text("about", "Archaeologian", """
                        Goes on digs from the Mission Board and brushes out what is buried there. It follows the rules of
                        the Adventurer: chances, armor, weapon, provisions and Totem.

                        - unlock: brush
                        """),
                new HandbookPage.Text("brush", "The brush", """
                        Without a brush it takes no mission. It fetches one from its collect inventory, or the Home Clerk
                        orders it.

                        The brush loses 1 durability per find. A failed dig costs it nothing. If it breaks, the finds still
                        come home.
                        """),
                new HandbookPage.Text("digs", "The digs", HandbookChapter.text("""
                        - Desert Well: %s
                        - Warm Ocean Ruins: %s
                        - Cold Ocean Ruins: %s
                        - Pyramid Excavation: %s
                        - Trail Ruins: %s
                        """,
                        desertWell.dig(), warmRuin.dig(), coldRuin.dig(), pyramid.dig(), trailRuins.dig())),
                new HandbookPage.Text("finds", "The finds", HandbookChapter.text("""
                        A success brings one more find per %d skill levels above the dig's level.

                        Smithing templates are rare and come from trail ruins only.
                        """,
                        MissionRules.LEVELS_PER_EXTRA_ROLL))
        };
    }

    private static HandbookPage[] cartographer() {
        return new HandbookPage[] {
                new HandbookPage.Text("about", "Cartographer", """
                        Searches for a place and brings back a map to it. Put a cartography table into a Station Types slot
                        of a Mission Board.

                        Gear, provisions and Totem work as for the Adventurer. Provisions are used up, though they add
                        nothing to a search.
                        """),
                new HandbookPage.Text("targets", "Biomes", HandbookChapter.text("""
                        - Desert: %s
                        - Jungle: %s
                        - Badlands: %s
                        - Cherry Grove: %s
                        - Mushroom Fields: %s
                        """,
                        mapTarget("map_desert"), mapTarget("map_jungle"), mapTarget("map_badlands"), mapTarget("map_cherry_grove"),
                        mapTarget("map_mushroom_fields"))),
                new HandbookPage.Text("structures", "Structures", HandbookChapter.text("""
                        - Village: %s
                        - Shipwreck: %s
                        - Pillager Outpost: %s
                        - Desert Pyramid: %s
                        - Jungle Temple: %s
                        - Trail Ruins: %s
                        """,
                        mapTarget("map_village"), mapTarget("map_shipwreck"), mapTarget("map_pillager_outpost"),
                        mapTarget("map_desert_pyramid"), mapTarget("map_jungle_temple"), mapTarget("map_trail_ruins"))),
                new HandbookPage.Text("far_structures", "Far structures", HandbookChapter.text("""
                        - Trial Chambers: %s
                        - Ocean Monument: %s
                        - Woodland Mansion: %s
                        - Stronghold: %s
                        - Ancient City: %s
                        """,
                        mapTarget("map_trial_chambers"), mapTarget("map_monument"), mapTarget("map_mansion"),
                        mapTarget("map_stronghold"), mapTarget("map_ancient_city"))),
                new HandbookPage.Text("dimensions", "Nether and End", HandbookChapter.text("""
                        A Nether or End Upgrade on the Mission Board adds these:

                        - Nether Fortress: %s
                        - Bastion Remnant: %s
                        - End City (End Upgrade): %s

                        The map shows that dimension, and its tooltip states X and Z.
                        """,
                        mapTarget("map_fortress"), mapTarget("map_bastion"), mapTarget("map_end_city"))),
                new HandbookPage.Text("search", "The search", HandbookChapter.text("""
                        It searches ring by ring from the Mission Board (Nether: its X and Z divided by %d; End: 0/0), biomes
                        every %d blocks. A mission day is worth %d biome
                        samples or %d places where a structure could be, up to twice as many at level %d (default).

                        The server searches a little each tick, one search at a time. A long one brings the settler home late.
                        """,
                        MapTarget.NETHER_SCALE, MapSearches.SAMPLE_SPACING_BLOCKS,
                        CivModConfig.MAP_SEARCH_BIOME_SAMPLES_PER_DAY.getDefault(),
                        CivModConfig.MAP_SEARCH_STRUCTURE_CANDIDATES_PER_DAY.getDefault(), SkillRules.MAX_LEVEL)),
                new HandbookPage.Text("repeat", "Another place", HandbookChapter.text("""
                        The settlement remembers every place it got a map to. The next map for the same target leads somewhere else.

                        Another structure will do. A biome must be at least %d blocks from the known places, %d in a Large Biomes
                        world (default).
                        """,
                        CivModConfig.MAP_SEARCH_BIOME_REPEAT_DISTANCE.getDefault(),
                        CivModConfig.MAP_SEARCH_BIOME_REPEAT_DISTANCE.getDefault() * MapSearches.LARGE_BIOMES_FACTOR)),
                new HandbookPage.Text("map", "The map", """
                        There is no success roll: a found place means success, nothing found means failure. It can still die.

                        The map carries the target's name and marks the spot. The Cartographer has only found hints and
                        never went there.
                        """)
        };
    }

    private static String mapTarget(String name) {
        JsonObject file = HandbookChapter.shippedData("civmod/mission/" + name + ".json").getAsJsonObject();
        int days = file.get("days").getAsInt();
        return HandbookChapter.text("skill %d, %d %s", file.get("recommended_level").getAsInt(), days, days == 1 ? "day" : "days");
    }

    /** The numbers of a shipped mission file that the book states; {@code maxRolls} is {@code rolls} without a range. */
    private record MissionNumbers(int level, int days, int rolls, int maxRolls) {

        private String dig() {
            return HandbookChapter.text("skill %d, %d %s, %d to %d finds", level, days, days == 1 ? "day" : "days", rolls, maxRolls);
        }
    }

    private static MissionNumbers mission(String name) {
        JsonObject file = HandbookChapter.shippedData("civmod/mission/" + name + ".json").getAsJsonObject();
        int rolls = file.get("rolls").getAsInt();
        return new MissionNumbers(file.get("recommended_level").getAsInt(), file.get("days").getAsInt(), rolls,
                file.has("rolls_max") ? file.get("rolls_max").getAsInt() : rolls);
    }
}
