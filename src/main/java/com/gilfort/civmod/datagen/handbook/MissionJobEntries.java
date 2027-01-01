package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.CivMod;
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

    /** The numbers of a shipped mission file that the book states. */
    private record MissionNumbers(int level, int days, int rolls) {
    }

    private static MissionNumbers mission(String name) {
        JsonObject file = HandbookChapter.shippedData("civmod/mission/" + name + ".json").getAsJsonObject();
        return new MissionNumbers(file.get("recommended_level").getAsInt(), file.get("days").getAsInt(), file.get("rolls").getAsInt());
    }
}
