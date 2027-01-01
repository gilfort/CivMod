package com.gilfort.civmod.datagen.handbook;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.StudyShare;
import com.gilfort.civmod.api.Entertain;
import com.gilfort.civmod.api.FarmCurve;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.api.ServiceAct;
import com.gilfort.civmod.api.SimpleCollectionProfile;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.job.AdministratorDuty;
import com.gilfort.civmod.job.AnimalFarmerProfile;
import com.gilfort.civmod.job.BardProfile;
import com.gilfort.civmod.job.BeekeeperProfile;
import com.gilfort.civmod.job.DoctorNumbers;
import com.gilfort.civmod.job.FireWard;
import com.gilfort.civmod.job.FishermanProfile;
import com.gilfort.civmod.job.LumberjackOutput;
import com.gilfort.civmod.job.LumberjackProfile;
import com.gilfort.civmod.job.MinerProfile;
import com.gilfort.civmod.job.MinerWeights;
import com.gilfort.civmod.job.NetherTrips;
import com.gilfort.civmod.job.NetherminerSupply;
import com.gilfort.civmod.job.ServiceRound;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.job.UndertakerNumbers;
import com.gilfort.civmod.job.UndertakerRules;
import com.gilfort.civmod.job.SettlerSchool;
import com.gilfort.civmod.job.StudyMaterial;
import com.gilfort.civmod.job.StudyMaterials;
import com.gilfort.civmod.job.ToolTiers;
import com.gilfort.civmod.job.VeggyFarmerProfile;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.mission.EquipmentRules;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.mission.OutcomeRules;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Bonuses;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.SettlementColors;
import com.gilfort.civmod.settlement.SettlementNaming;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.Shrine;
import com.google.gson.JsonElement;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryParentModel;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredHolder;

/**
 * The Jobs map entries of the collecting, mission, service and settlement Jobs, the Gatherer family included (#445).
 * <p>
 * Map area: above the core node, rows -2 to -10, columns -10 to 10. One node per Job with the Job's id as entry id. A
 * Base Job hangs on the core node, a Specialization on its Base Job. The collecting Jobs stand left of the middle, the
 * others right of it.
 */
final class CollectingAndServiceJobEntries {

    private CollectingAndServiceJobEntries() {
    }

    /**
     * @param jobs the Jobs map
     * @param core its core node
     */
    static void add(JobsChapter jobs, BookEntryModel core) {
        addCollecting(jobs, core);
        addGathererFamily(jobs, core);
        addServices(jobs, core);
    }

    private static void addCollecting(JobsChapter jobs, BookEntryModel core) {
        jobs.node("lumberjack", "Lumberjack", ModItems.LUMBERJACK_BLOCK.get(), lumberjack())
                .withLocation(-3, -2).withParent(branch(core));
        BookEntryModel miner = jobs.node("miner", "Miner", ModItems.MINER_BLOCK.get(), miner())
                .withLocation(-5, -3).withParent(branch(core));
        jobs.node("netherminer", "Netherminer", Items.OBSIDIAN, netherminer())
                .withLocation(-7, -3).withParent(miner);
        jobs.node("fisherman", "Fisherman", ModItems.FISHERMAN_BLOCK.get(), fisherman())
                .withLocation(-3, -4).withParent(branch(core));
    }

    private static void addGathererFamily(JobsChapter jobs, BookEntryModel core) {
        BookEntryModel gatherer = jobs.node("gatherer", "Gatherer", ModItems.GATHERER_BLOCK.get(), gatherer())
                .withLocation(-4, -7).withParent(branch(core));
        jobs.node("plantation_farmer", "Plantation Farmer", Items.BAMBOO, plantationFarmer())
                .withLocation(-7, -5).withParent(gatherer);
        jobs.node("veggy_farmer", "Veggy Farmer", ModItems.SCARECROW.get(), veggyFarmer())
                .withLocation(-9, -6).withParent(gatherer);
        jobs.node("animal_farmer", "Animal Farmer", Items.HAY_BLOCK, animalFarmer())
                .withLocation(-9, -8).withParent(gatherer);
        jobs.node("beekeeper", "Beekeeper", Items.BEEHIVE, beekeeper())
                .withLocation(-7, -9).withParent(gatherer);
    }

    private static void addServices(JobsChapter jobs, BookEntryModel core) {
        BookEntryModel adventurer = jobs.node("adventurer", "Adventurer", ModItems.MISSION_BOARD.get(), adventurer())
                .withLocation(3, -2).withParent(branch(core));
        MissionJobEntries.add(jobs, adventurer);
        ArchaeologianEntry.add(jobs, adventurer);
        jobs.node("bard", "Bard", ModItems.STAGE_BLOCK.get(), bard()).withLocation(5, -3).withParent(branch(core));
        jobs.node("doctor", "Doctor", ModItems.INFIRMARY.get(), doctor()).withLocation(3, -4).withParent(branch(core));
        jobs.node("undertaker", "Undertaker", ModItems.MORTUARY.get(), undertaker())
                .withLocation(5, -5).withParent(branch(core));
        jobs.node("tavern_host", "Tavern Host", ModItems.PANTRY_BLOCK.get(), tavernHost())
                .withLocation(3, -6).withParent(branch(core));
        jobs.node("priest", "Priest", Items.BELL, priest()).withLocation(5, -7).withParent(branch(core));
        jobs.node("administrator", "Administrator", Items.WRITABLE_BOOK, administrator())
                .withLocation(3, -8).withParent(branch(core));
        jobs.node("teacher", "Teacher", ModItems.TEACHERS_DESK.get(), teacher()).withLocation(5, -9).withParent(branch(core));
        jobs.node("researcher", "Researcher", ModItems.RESEARCHER_BLOCK.get(), researcher())
                .withLocation(3, -10).withParent(branch(core));
    }

    /** The line from the core node to a Base Job: up the middle of the map first, then sideways to the node. */
    private static BookEntryParentModel branch(BookEntryModel core) {
        return BookEntryParentModel.create(core.getId()).withLineReversed(true);
    }

    private static HandbookPage[] lumberjack() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Lumberjack", """
                        Works at a log and brings in wood. The trees stay standing.

                        Craft the Lumberjack Block from 4 planks, a barrel and a stone axe. The settler needs an axe.
                        """),
                new HandbookPage.Text("forest", "The forest", HandbookChapter.text("""
                        Without a marked log it takes one within %d blocks of its block.

                        Once a day it counts the logs within %d blocks per block level. Below %d it stops, from %d on it
                        works at full speed (default). Stripped logs do not count.
                        """,
                        LumberjackProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.LUMBERJACK),
                        CivModConfig.LUMBERJACK_MINIMUM_LOGS.getDefault(),
                        CivModConfig.LUMBERJACK_FULL_LOGS.getDefault())),
                new HandbookPage.Text("finds", "What it brings", HandbookChapter.text("""
                        %d %% are logs of the woods it counted. The rest is sticks, saplings and, near oak or dark oak,
                        apples.

                        The Workers tab can add leaves, which need shears. With a Silk Touch axe the rest is leaves only.
                        The Found tab switches woods off.
                        """,
                        HandbookChapter.percent(LumberjackOutput.COMMON_SHARE))),
                new HandbookPage.Text("mushrooms", "Huge mushrooms", """
                        Mushroom stems count as logs. Brown and red huge mushrooms give mushrooms, crimson and warped
                        fungi give stems.

                        Instead of a sapling, a huge fungus gives a fungus, a wart block or shroomlight. No shears needed.

                        Mushroom blocks need a Silk Touch axe.
                        """)
        };
    }

    private static HandbookPage[] miner() {
        MinerWeights weights = MinerWeights.merge(List.of(HandbookChapter.shippedData("civmod_miner/weights.json")));
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Miner", """
                        Works at stone or ore and brings in both without digging anything away.

                        Craft the Miner Block from 4 planks, a barrel and a stone pickaxe. The settler needs a pickaxe.
                        """),
                new HandbookPage.Text("survey", "The survey", HandbookChapter.text("""
                        Without a marked block it takes open stone or ore within %d blocks.

                        It surveys all heights within %d blocks per block level, around the first marked block or else its
                        JobBlock. It looks again only when that area changes.

                        Netherrack, blackstone, basalt, glowstone, soul sand, soul soil and magma count as stone there.
                        """,
                        MinerProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.MINER))),
                new HandbookPage.Text("finds", "What it brings", HandbookChapter.text("""
                        Only kinds the survey found. Ore is %s %% of the finds at skill 1 and %d %% at skill %d
                        (default).

                        Some ores need a better pickaxe. Fortune and Silk Touch work. The Found tab switches kinds off.
                        """,
                        HandbookChapter.percentWithDecimal(1 - weights.stoneShare(1)),
                        HandbookChapter.percent(1 - weights.stoneShare(SkillRules.MAX_LEVEL)),
                        SkillRules.MAX_LEVEL))
        };
    }

    private static HandbookPage[] netherminer() {
        MinerWeights weights = MinerWeights.merge(List.of(HandbookChapter.shippedData("civmod_miner/netherminer.json")));
        double stones = weights.stoneShare(1);
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Netherminer", """
                        A Specialization of the Miner: put obsidian into a Station Types slot of a Miner Block.

                        The settler needs a pickaxe and shares the block's place with the Miner.
                        """),
                new HandbookPage.Text("portal", "The portal", HandbookChapter.text("""
                        It takes the nearest lit nether portal within %d blocks, or one marked with the Scroll of Assignment.
                        Several settlers may use one.

                        It is gone for the working day and comes back with what a Miner would have made in that time.
                        """,
                        MinerProfile.AUTO_SEARCH_HORIZONTAL)),
                new HandbookPage.Text("away", "Behind the portal", """
                        It gets hungry and eats from its pockets. Starving, it brings nothing.

                        Lose the portal, the block or the job and it is back at once with what it has. It leaves only once
                        a day. Days you miss count the same.
                        """),
                new HandbookPage.Text("danger", "Danger", HandbookChapter.text("""
                        Each hour there it has a %d %% chance to take %d to %d damage (default). Armor lowers it and
                        wears. It never dies there.

                        It leaves with %d %% health or more and not hungry. Below %d %% health it returns at once.
                        """,
                        CivModConfig.NETHERMINER_HIT_CHANCE_PERCENT.getDefault(), CivModConfig.NETHERMINER_DAMAGE_MIN.getDefault(),
                        CivModConfig.NETHERMINER_DAMAGE_MAX.getDefault(), NetherTrips.LEAVE_HEALTH_PERCENT,
                        ThreatRules.SEVERE_BELOW_PERCENT)),
                new HandbookPage.Text("potions", "Fire Resistance", HandbookChapter.text("""
                        It takes up to %d potions from its collect inventory. A potion halves %d hits, a long one %d, and
                        Fire Resistance II cancels %d. It drinks the next one when a hit finds none left. What is left
                        expires that night.

                        With none there, Auto supply orders them. It leaves anyway.
                        """,
                        NetherminerSupply.CARRIED, FireWard.HITS, FireWard.LONG_HITS, FireWard.LEVEL_II_HITS)),
                new HandbookPage.Text("armor", "Armor", """
                        Armor or cloth, both meet its clothing need. With Auto supply the Clerk orders armor if the
                        settlement has it or can make it, else cloth.

                        With an Administrator, chat tells you when it comes back severely injured.
                        """),
                new HandbookPage.Text("finds", "What it brings", HandbookChapter.text("""
                        Netherrack is %d %% of the finds, quartz %d %%, ancient debris %s %% (default).

                        The rest is blackstone, basalt, soul sand and soil, magma, glowstone and nether gold. Ancient debris
                        needs a diamond pickaxe.
                        """,
                        HandbookChapter.percent(share(weights.stones(), "netherrack") * stones),
                        HandbookChapter.percent(share(weights.ores(), "nether_quartz_ore") * (1 - stones)),
                        HandbookChapter.percentWithDecimal(share(weights.ores(), "ancient_debris") * (1 - stones))))
        };
    }

    /** The share of a type within its group of a weight table. */
    private static double share(Map<Identifier, Double> group, String block) {
        double total = group.values().stream().mapToDouble(Double::doubleValue).sum();
        return group.get(Identifier.withDefaultNamespace(block)) / total;
    }

    private static HandbookPage[] fisherman() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Fisherman", HandbookChapter.text("""
                        Casts a line from the shore and brings in fish.

                        Craft the Fisherman Block from 4 planks, a barrel and a raw fish. The settler needs a fishing rod.
                        A modded rod of a higher tool tier is faster, up to %d %% speed.
                        """,
                        HandbookChapter.percent(ToolTiers.multiplier(ToolTiers.MAX_TIER)))),
                new HandbookPage.Text("water", "The water", HandbookChapter.text("""
                        It needs 5 by 5 open water, 2 deep in the middle, and a place to stand within %d blocks. Without a
                        marked spot it looks within %d blocks.

                        With fewer than %d water source blocks within %d blocks per block level, each missing one costs
                        %d %% speed.
                        """,
                        Math.round(FishermanProfile.FISHING_REACH), FishermanProfile.AUTO_SEARCH_HORIZONTAL,
                        FishermanProfile.WATER_THRESHOLD, reach(ModJobs.FISHERMAN),
                        HandbookChapter.percent(
                                1 - FishermanProfile.waterProductivity(FishermanProfile.WATER_THRESHOLD - 1)))),
                new HandbookPage.Text("treasure", "Treasure", HandbookChapter.text("""
                        The treasure chance grows from %d %% to %d %% with skill. Luck of the Sea adds %d %% per level,
                        and Lure brings catches faster.

                        The Workers tab can turn treasure off, the Found tab single fish.
                        """,
                        HandbookChapter.percent(FishermanProfile.treasureChance(1, 0)),
                        HandbookChapter.percent(FishermanProfile.treasureChance(SkillRules.MAX_LEVEL, 0)),
                        HandbookChapter.percent(FishermanProfile.treasureChance(1, 1))))
        };
    }

    private static HandbookPage[] gatherer() {
        FarmCurve curve = farmCurve("gatherer");
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Gatherer", """
                        Picks wild plants bare-handed and leaves them standing: grass, ferns, bushes, mushrooms, leaf
                        litter, and berries that are ripe.

                        Craft the Gatherer Block from 4 planks, a barrel and wheat seeds.
                        """),
                new HandbookPage.Text("patch", "The patch", HandbookChapter.text("""
                        It works at a marked plant or one within %d blocks of its block. Once a day it counts the plants
                        within %d blocks per block level.

                        Bushes give a few crop seeds too. The Found tab switches kinds off.
                        """,
                        SimpleCollectionProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.GATHERER))),
                new HandbookPage.Text("size", "A bigger patch", HandbookChapter.text("""
                        With few plants it works at %d %% of the usual speed, and more plants raise that up to %d %%.

                        A level 1 block counts %d plants at most, a level %d block %d (default).
                        """,
                        HandbookChapter.percent(FarmCurve.BASE), HandbookChapter.percent(FarmCurve.MAX),
                        curve.cap(1), SettlementRules.MAX_LEVEL,
                        curve.cap(SettlementRules.MAX_LEVEL)))
        };
    }

    private static HandbookPage[] plantationFarmer() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Plantation Farmer", """
                        Unlocked with bamboo. It collects from sugar cane, bamboo, cactus, ripe cocoa, vines, melons,
                        pumpkins, kelp and sea pickles, and breaks none of them.

                        The settler needs an axe.
                        """),
                new HandbookPage.Text("plantation", "The plantation", HandbookChapter.text("""
                        It works at a marked plant or one within %d blocks, and counts them within %d blocks per block
                        level.

                        Each block of a tall plant counts. As with the Gatherer, a bigger plantation is faster.
                        """,
                        SimpleCollectionProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.PLANTATION_FARMER)))
        };
    }

    private static HandbookPage[] veggyFarmer() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Veggy Farmer", """
                        Unlocked with a composter. It collects from fully grown crops and nether wart without harvesting
                        them.

                        The settler needs a hoe, and the field needs a Scarecrow: a carved pumpkin, a hay bale and a
                        stick, crafted in a column.
                        """),
                new HandbookPage.Text("field", "The field", HandbookChapter.text("""
                        It uses a marked Scarecrow, or one within %d blocks of its block, and counts the crops within %d
                        blocks of it per block level.

                        As with the Gatherer, a bigger field is faster.
                        """,
                        VeggyFarmerProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.VEGGY_FARMER)))
        };
    }

    private static HandbookPage[] animalFarmer() {
        FarmCurve curve = farmCurve("animal_farmer");
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Animal Farmer", """
                        Unlocked with a hay bale. It collects meat, leather, eggs and more from grown farm animals
                        without hurting them.

                        The settler needs an axe, and the pasture a hay bale.
                        """),
                new HandbookPage.Text("food", "Feed", HandbookChapter.text("""
                        Taking an animal's drops costs %d Animal Feed from the collect inventory, for every kind of animal. Without it the farmer waits with "No food".

                        With shears there it shears sheep, with buckets it milks cows, with bowls it gets mooshroom stew.
                        These cost no food.
                        """,
                        AnimalFarmerProfile.FEED_PER_ROLL)),
                new HandbookPage.Text("herd", "The herd", HandbookChapter.text("""
                        It takes a hay bale within %d blocks and counts adults within %d blocks of it per block level.

                        A bigger herd is faster: %d animals count at level 1 (%d %% speed), %d at level %d (%d %%,
                        default).
                        """,
                        AnimalFarmerProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.ANIMAL_FARMER), curve.cap(1),
                        speedAtCap(curve, 1), curve.cap(SettlementRules.MAX_LEVEL), SettlementRules.MAX_LEVEL,
                        speedAtCap(curve, SettlementRules.MAX_LEVEL)))
        };
    }

    private static HandbookPage[] beekeeper() {
        FarmCurve curve = farmCurve("beekeeper");
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Beekeeper", HandbookChapter.text("""
                        Unlocked with a beehive. It takes honeycomb from hives and nests that hold honey, and the honey
                        stays in them.

                        The settler needs shears; modded ones of a higher tool tier are faster, up to %d %% speed.

                        Glass bottles in the collect inventory bring honey bottles from full hives.
                        """,
                        HandbookChapter.percent(ToolTiers.multiplier(ToolTiers.MAX_TIER)))),
                new HandbookPage.Text("hives", "The hives", HandbookChapter.text("""
                        It takes a hive within %d blocks and counts those with honey within %d blocks of it per block
                        level.

                        More hives are faster: %d count at level 1 (%d %% speed), %d at level %d (%d %%, default).
                        """,
                        BeekeeperProfile.AUTO_SEARCH_HORIZONTAL, reach(ModJobs.BEEKEEPER), curve.cap(1),
                        speedAtCap(curve, 1), curve.cap(SettlementRules.MAX_LEVEL), SettlementRules.MAX_LEVEL,
                        speedAtCap(curve, SettlementRules.MAX_LEVEL)))
        };
    }

    private static HandbookPage[] adventurer() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Adventurer", """
                        Goes on missions and brings back loot or villagers. There is no work place, only the board.

                        Craft the Mission Board from 4 planks, a barrel and leather boots.
                        """),
                offerPage(),
                new HandbookPage.Text("loot", "Where it goes", """
                        Loot comes from villages, dungeons and mineshafts. Higher levels reach shipwrecks, desert
                        pyramids, jungle temples and Pillager outposts.

                        A success brings what the chests there would hold.
                        """),
                new HandbookPage.Text("gear", "Armor and weapon", """
                        Armor counts as clothing here, cloth too. The Home Clerk orders armor, and a sword if the
                        settler carries no weapon.

                        You can hand it any sword, axe, spear, bow, crossbow or trident. It also leaves without one.
                        """),
                protectionPage(),
                new HandbookPage.Text("who", "Who goes", """
                        A free settler takes the hardest marked mission its skill reaches.

                        Right-click a marked mission to give it to one settler, whatever the skill. A hurt settler stays
                        home.
                        """),
                new HandbookPage.Text("trip", "The trip", HandbookChapter.text("""
                        Settlers set out in the morning, before %s, and return in the evening of the last day. The board
                        shows how many days a mission takes.

                        Loot goes to the drop-off.
                        """,
                        HandbookChapter.clock(MissionRules.DEPARTURE_END))),
                riskPage(),
                provisionsPage(),
                new HandbookPage.Text("totem", "A second chance", """
                        Put a Totem of Undying into the offhand or a pocket of a settler. If the mission would end in
                        its death, the Totem is used up and the outcome is rolled once more.

                        A second death stands. The board shows who carries a Totem.
                        """),
                new HandbookPage.Text("rewards", "Rewards", HandbookChapter.text("""
                        A success pays one extra loot roll per %d skill levels above the mission's level.

                        Some missions bring villagers instead of loot. More skill means fewer nitwits. Harder missions
                        and a higher board give more EXP, a failure less.
                        """,
                        MissionRules.LEVELS_PER_EXTRA_ROLL))
        };
    }

    private static HandbookPage protectionPage() {
        EquipmentRules rules = EquipmentRules.FALLBACK;
        return new HandbookPage.Text("protection", "Gear and death", HandbookChapter.text("""
                Armor takes away up to %d %% of the death chance per piece, the weapon up to %d %%, by material.
                Netherite counts in full. Protection and damage enchantments add %d %% per level.

                Below %d %% there is no death. Each mission day costs %d durability per piece (default).
                """,
                HandbookChapter.percent(rules.armorPerPiece()), HandbookChapter.percent(rules.weaponShare()),
                HandbookChapter.percent(rules.enchantmentPerLevel()), HandbookChapter.percent(rules.deathFloor()), rules.wearPerDay()));
    }

    private static HandbookPage provisionsPage() {
        EquipmentRules rules = EquipmentRules.FALLBACK;
        return new HandbookPage.Text("provisions", "Provisions", HandbookChapter.text("""
                A settler leaves with %d food per mission day, taken from its pockets and then from a Pantry. It is
                used up.

                The full ration adds %d %% to success, up to 100 %% (default), and then there is no death. Less food
                adds less. It leaves either way.
                """,
                rules.foodPerDay(), HandbookChapter.percent(rules.provisionBonus())));
    }

    private static HandbookPage offerPage() {
        Job adventurer = ModJobs.ADVENTURER.get();
        // A board of level 1 has one Station Types slot; the page states the offer with that slot still empty.
        Map<Job, Integer> offer = MissionRules.quotas(List.of(adventurer), 1, 1);
        return new HandbookPage.Text("offer", "The offer", HandbookChapter.text("""
                Without Specializations the Missions tab offers %d missions per block level, new ones every day.

                Click one to mark it. Settlers only take marked missions, and a marked one stays on the board. "Auto"
                chooses missions that get marked on their own.
                """,
                offer.get(adventurer)));
    }

    private static HandbookPage riskPage() {
        MissionRules.Chances even = MissionRules.chances(OutcomeRules.FALLBACK, 1, 1);
        return new HandbookPage.Text("risk", "Risk", HandbookChapter.text("""
                At the mission's level: %d %% success, %d %% death, the rest fails and brings no loot (default). More
                skill helps, less hurts.

                A settler who dies out there is gone for good, with all it carried.
                """,
                HandbookChapter.percent(even.success()), HandbookChapter.percent(even.death())));
    }

    private static HandbookPage[] bard() {
        List<ServiceAct> acts = new BardProfile().acts();
        ServiceAct round = act(acts, ServiceAct.Kind.ROUND);
        ServiceAct stage = act(acts, ServiceAct.Kind.STATIONARY);
        Entertain music = (Entertain) stage.effects().getFirst();
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Bard", """
                        Plays music that raises the Entertainment of settlers. All it needs is its Stage.

                        Craft the Stage Block from 4 planks, a barrel and a note block.
                        """),
                new HandbookPage.Text("day", "A Bard's day", HandbookChapter.text("""
                        From %s to %s it visits settlers at work and plays %d seconds, one visit per block level.

                        From %s to %s it plays on its Stage. Both reach %d blocks (default).
                        """,
                        HandbookChapter.clock(round.start()), HandbookChapter.clock(round.end()),
                        HandbookChapter.seconds(ServiceRound.STOP_TICKS),
                        HandbookChapter.clock(stage.start()), HandbookChapter.clock(stage.end()),
                        Math.round(stage.radius()))),
                new HandbookPage.Text("music", "The music", HandbookChapter.text("""
                        A listener gets %d point from a visit and %d from the evening, once a day each. Every skill level
                        adds %d %% (default).

                        With the bound scroll, pick a block within %d blocks as the center of the evening show.
                        """,
                        Math.round(((Entertain) round.effects().getFirst()).points()), Math.round(music.points()),
                        Math.round(music.percentPerLevel()), SettlementRules.MAX_SOUND_DISTANCE))
        };
    }

    private static HandbookPage[] teacher() {
        ChildRules rules = HandbookChapter.childRules();
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Teacher", HandbookChapter.text("""
                        Teaches the children of the settlement at its desk from %s to %s (default). Outside these hours
                        it does its other Jobs. A day in class can raise a child's education.

                        Craft the Teacher's Desk from 4 planks, a barrel and a book. One Teacher per desk.
                        """,
                        HandbookChapter.clock(rules.schoolHours().start()), HandbookChapter.clock(rules.schoolHours().end()))),
                new HandbookPage.Text("class", "The class", HandbookChapter.text("""
                        Children sit on Cushions within %d blocks of the desk, one per seat. A Teacher has %d places
                        (default). The oldest children get them first.

                        A Blackboard is decoration for the wall, made of 5 planks and black dye.
                        """,
                        SettlerSchool.SEAT_RADIUS_BLOCKS, rules.seatsPerTeacher())),
                new HandbookPage.Text("pay", "Experience", HandbookChapter.text("""
                        For each day that counts for at least one child, the Teacher earns %d EXP times the block level
                        (default).
                        """,
                        rules.teacherExp()))
        };
    }

    private static HandbookPage[] researcher() {
        return Stream.of(researcherStudying(), researcherImproving()).flatMap(Arrays::stream).toArray(HandbookPage[]::new);
    }

    /** The job, its material and what becomes of it. */
    private static HandbookPage[] researcherStudying() {
        StudyMaterial writableBook = studyMaterial("writable_book");
        StudyMaterial book = studyMaterial("book");
        StudyMaterial paper = studyMaterial("paper");
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Researcher", """
                        Studies at its desk during the work day. One Researcher per desk.

                        Craft the Researcher's Desk from 2 planks, a book, 2 bookshelves and a barrel.
                        """),
                new HandbookPage.Text("material", "Material", HandbookChapter.text("""
                        Material lies in the desk. One item takes %d seconds.

                        Books and quill go first (%d EXP), then books (%d), then paper (%d). A book and quill with writing in it stays.

                        Without material the settler goes to its next job.
                        """,
                        StudyMaterials.STUDY_TICKS / 20, writableBook.exp(), book.exp(), paper.exp())),
                new HandbookPage.Text("supply", "Supply", HandbookChapter.text("""
                        The desk is kept stocked from the Home Clerk: %d books and quill, %d books and %d paper (default). A kind is fetched once less than half is left.

                        A Deliveryman brings it; without one the settler carries it.

                        On the Materials tab of the desk, a click switches a kind off: it is neither studied nor ordered.
                        """,
                        writableBook.stock(), book.stock(), paper.stock())),
                new HandbookPage.Text("keeping", "Keeping material", HandbookChapter.text("""
                        Sometimes the item is not used up; the EXP counts all the same. The chance grows with the level the Researcher works at, from 1 to %d (default):

                        Paper: %d %% to %d %%
                        Book: %d %% to %d %%
                        Book and quill: %d %% to %d %%
                        """,
                        SkillRules.MAX_LEVEL,
                        HandbookChapter.percent(paper.keepChance(1)), HandbookChapter.percent(paper.keepChance(SkillRules.MAX_LEVEL)),
                        HandbookChapter.percent(book.keepChance(1)), HandbookChapter.percent(book.keepChance(SkillRules.MAX_LEVEL)),
                        HandbookChapter.percent(writableBook.keepChance(1)),
                        HandbookChapter.percent(writableBook.keepChance(SkillRules.MAX_LEVEL))))
        };
    }

    /** What studying does for the settler's improvements. */
    private static HandbookPage[] researcherImproving() {
        Improvement deepStudy = JobBasics.shippedImprovement("deep_study");
        List<Improvement.Tier> deepTiers = deepStudy.tiers();
        return new HandbookPage[] {
                new HandbookPage.Text("share", "Improvements", HandbookChapter.text("""
                        On top, each item puts %d %% of its EXP (%d %% at level %d) into one improvement of one of its jobs, the Researcher included. No other job gains skill EXP.

                        It draws among the ones you chose. Without an open choice it draws one and keeps it for one tier.
                        """,
                        StudyShare.PERCENT, StudyShare.MASTER_PERCENT, SkillRules.MAX_LEVEL)),
                new HandbookPage.Text("share_rules", "What counts", """
                        Talent and education of the improved job and joint research add to it. Book knowledge does not fill from it, and no master earns from it.

                        With nothing left to research, the settler orders nothing, keeps its material and goes to its next job.
                        """),
                new HandbookPage.Text("deep_study", "Deep Study", HandbookChapter.text("""
                        The Researcher's own improvement. Each tier adds %d points to the share, also while Deep Study itself is studied.

                        Tiers cost %s EXP and need Researcher skill %s (default).
                        """,
                        deepStudy.percentPerTier(),
                        deepTiers.stream().map(tier -> String.valueOf(tier.cost())).collect(Collectors.joining(", ")),
                        deepTiers.stream().map(tier -> String.valueOf(tier.minSkill())).collect(Collectors.joining(", ")))),
                new HandbookPage.Text("surprise", "Surprise", HandbookChapter.text("""
                        Rarely (%d %% per item) studying brings a surprise: %d EXP into an improvement of one of its jobs that you did not choose.

                        It fills tiers while the job skill allows; the rest is lost. A speech bubble and a diary line tell you.
                        """,
                        HandbookChapter.percent(StudyMaterial.SURPRISE_CHANCE), StudyShare.SURPRISE_EXP))
        };
    }

    private static StudyMaterial studyMaterial(String name) {
        return StudyMaterial.CODEC.parse(JsonOps.INSTANCE, HandbookChapter.shippedData("civmod_study_materials/" + name + ".json"))
                .getOrThrow();
    }

    private static HandbookPage[] doctor() {
        DoctorNumbers numbers = jobNumbers("doctor", DoctorNumbers.CODEC);
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Doctor", """
                        Treats hurt settlers at the Infirmary during the work day. They walk there on their own.

                        Craft the Infirmary from 4 planks, a barrel and a golden apple.
                        """),
                new HandbookPage.Text("supplies", "Supplies", HandbookChapter.text("""
                        A water bottle and kelp heal %d health points (default). Potions of Healing and Regeneration fill
                        a store the Doctor shares out.

                        Put them in the collect inventory, or let a Clerk supply them.
                        """,
                        numbers.pointsPerDoseOrDefault())),
                new HandbookPage.Text("beds", "Beds", HandbookChapter.text("""
                        Use the bound scroll on beds within %d blocks: %d per block level. The badly hurt lie in them.

                        A treatment takes %d seconds at skill 1 and %d at skill %d (default).
                        """,
                        numbers.bedRadiusOrDefault(), numbers.bedsPerLevelOrDefault(),
                        numbers.treatmentSecondsOrDefault().atSkill1(),
                        numbers.treatmentSecondsOrDefault().atSkill100(), SkillRules.MAX_LEVEL))
        };
    }

    private static HandbookPage[] undertaker() {
        UndertakerNumbers numbers = jobNumbers("undertaker", UndertakerNumbers.CODEC);
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Undertaker", HandbookChapter.text("""
                        Carries the dead to the Mortuary, also from up to %d blocks past the border.

                        With a Totem of Undying in the Mortuary it brings them back to life, also from their graves.
                        """,
                        Math.round(UndertakerRules.FETCH_RANGE_PAST_BORDER_BLOCKS))),
                new HandbookPage.Text("burial", "Burials", HandbookChapter.text("""
                        Without a Totem it buries them. That takes a Gravestone and a grave spot. Use the bound scroll on
                        the ground to mark up to %d spots.

                        What the dead carried goes to the drop-off.
                        """,
                        GraveSpots.MAX_SPOTS)),
                new HandbookPage.Text("skill", "Practice", HandbookChapter.text("""
                        A ceremony takes %d seconds. Skill can save the Totem, up to %d %% of the time (default), and
                        makes the Undertaker quicker and tougher on the way to a corpse.

                        It orders Gravestones from a Clerk on its own, but never Totems.
                        """,
                        numbers.ceremonySecondsOrDefault(),
                        Math.round(numbers.keepChanceOrDefault().maxPercent()))),
                new HandbookPage.Recipes("recipes", ModItems.MORTUARY.getId(), ModItems.GRAVESTONE.getId())
        };
    }

    private static HandbookPage[] tavernHost() {
        Job host = ModJobs.TAVERN_HOST.get();
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Tavern Host", HandbookChapter.text("""
                        Runs the Pantry, where settlers fetch their meals. It takes only food, drinks, and empty bowls
                        and bottles: %d slots, %d at level %d.

                        Craft the Pantry from a barrel and bread.
                        """,
                        SettlementRules.storageSlots(host, 1),
                        SettlementRules.storageSlots(host, SettlementRules.MAX_LEVEL), SettlementRules.MAX_LEVEL)),
                new HandbookPage.Text("serving", "At the counter", HandbookChapter.text("""
                        Settlers can help themselves. A meal handed out by the Host fills %d %% more per skill level.

                        The Host serves until %s and keeps the tavern open in the evening. Mark stand spots with the bound
                        scroll to say where it waits.
                        """,
                        HandbookChapter.percent(SettlerFood.COUNTER_MEAL_BONUS_PER_LEVEL),
                        HandbookChapter.clock(ClerkStorage.TAVERN_SHIFT_END))),
                innPage(),
                tillPage()
        };
    }

    private static HandbookPage innPage() {
        InnRules inn = HandbookChapter.innRules();
        EntertainmentRules entertainment = HandbookChapter.entertainmentRules();
        return new HandbookPage.Text("inn", "The inn", HandbookChapter.text("""
                Use the bound scroll on beds within %d blocks, %d per block level, and the Pantry is an inn.

                With a Host, visitors may come and stay %d to %d days. To hire one, right-click it with its price.
                Inns per settlement: %d (default).
                """,
                entertainment.tavernRadius(), inn.bedsPerLevel(), inn.minStayDays(), inn.maxStayDays(),
                CivModConfig.MAX_INNS_PER_SETTLEMENT.getDefault()));
    }

    private static HandbookPage tillPage() {
        return new HandbookPage.Text("till", "The till", HandbookChapter.text("""
                A visitor that ate or drank in the evening pays into the Pantry's till. Emeralds per evening: %d (default).

                Take them from the Pantry window, or with a hopper below, which empties the till before the food.

                The till holds %d. With a full till the visitor still eats and drinks, and its payment is lost.
                """,
                HandbookChapter.innRules().eveningPrice(), JobBlockEntity.TILL_CAPACITY));
    }

    private static HandbookPage[] priest() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Priest", HandbookChapter.text("""
                        A second Job of the Center Block.

                        Once a day the block glows for an hour, starting between %s and %s. Only then does the Priest
                        work: it walks up to the block and prays.
                        """,
                        HandbookChapter.clock(Shrine.EARLIEST_START), HandbookChapter.clock(Shrine.LATEST_START))),
                new HandbookPage.Text("prayers", "Prayers", HandbookChapter.text("""
                        A prayer takes %d seconds. It brings a new settler with a chance of %d %%, plus %s %% per skill
                        level, if there is a free bed and room for one.

                        Success keeps the glow for another hour. Failure ends it.
                        """,
                        HandbookChapter.seconds(Shrine.PRAYER_TICKS), HandbookChapter.percent(Shrine.chance(0)),
                        HandbookChapter.percentWithDecimal(Shrine.chance(1) - Shrine.chance(0)))),
                new HandbookPage.Text("blessing", "Blessing", HandbookChapter.text("""
                        Every prayer, answered or not, speeds up work in the whole settlement by %d %% for %d hours.
                        """,
                        HandbookChapter.percent(Bonuses.Kind.WORK_SPEED.factor() - 1),
                        Bonuses.BLESSING_TICKS / DayClock.HOUR_TICKS))
        };
    }

    private static HandbookPage[] administrator() {
        return new HandbookPage[] {
                new HandbookPage.Text("job", "Administrator", """
                        A Job of the Center Block. The settler stays at the block during the workday.

                        In that settler's window, the Overview tab offers "Manage settlement". It opens the window of the
                        whole settlement, with the tabs Chronicle, Settlement and Roster.

                        The window closes if the settler loses the Job or dies, or if you walk away.
                        """),
                new HandbookPage.Text("work", "Work", HandbookChapter.text("""
                        The workday runs from 06:00 to about 18:00. A time window narrows it.

                        The settler earns %d EXP per block level for every full hour on duty, also while you are away.
                        Breaks, meals and conversations count. Another Job, lying as a patient, foraging, a Book of
                        Knowledge and standing idle because it starves or is blocked do not.
                        """,
                        ModJobs.ADMINISTRATOR.get().baseExp())),
                new HandbookPage.Text("bonus", "Bonus", HandbookChapter.text("""
                        While it is on duty in its shift, every member gets more work EXP: 1 %% per %d skill levels, at most
                        %d %%. It adds to talent and education. Study EXP, XP and apprentices get none.

                        Several Administrators: the best one counts. An unloaded one counts as last seen, also for
                        time you are away.
                        """,
                        AdministratorDuty.SKILL_LEVELS_PER_PERCENT,
                        SkillRules.MAX_LEVEL / AdministratorDuty.SKILL_LEVELS_PER_PERCENT)),
                new HandbookPage.Text("chronicle", "Chronicle tab", HandbookChapter.text("""
                        The record of the settlement, newest line first, each with its day: the founding, every settler
                        who joins, is born, grows up, dies or is brought back, every good or bad week that starts,
                        and a settler's first masterwork, level %d and first successful mission in a Job.

                        It shows %d lines. "Load more" adds %d older ones.

                        It is written without an Administrator too, and it is lost when the settlement dissolves. Day 1
                        is the day of the founding.
                        """,
                        SkillRules.MAX_LEVEL, ChronicleTabData.PAGE_SIZE, ChronicleTabData.PAGE_SIZE)),
                new HandbookPage.Text("settlement", "Settlement tab", HandbookChapter.text("""
                        The numbers: the Administrator's EXP bonus, settlers, children, and the births and deaths since the
                        founding. Under the colours it lists the good and bad weeks that run, with the days left, today
                        included.

                        Name the settlement with 1 to %d characters, and pick its colour from %d swatches: red and black
                        are not offered. The outline and the names change at once. Old lines keep the old name. Only
                        members of the settlement may do both.

                        "Try again" makes every loaded settler whose Job is waiting check again at once, and the window
                        says how many there were. The others check when they load.
                        """,
                        SettlementNaming.MAX_LENGTH, SettlementColors.selectable().size())),
                new HandbookPage.Text("roster", "Roster tab", """
                        Every settler with its name, its Jobs and their levels, and the needs it is missing, such as
                        "Fire, Bed" or a tool. Only the needs up to the settler's own tier count.

                        A settler that is far away or not loaded is shown as it was last seen.

                        The Jobs button lists every Job with the places taken and offered, such as "Miner: 0/1". A
                        Specialization shares the places of its Base Job.
                        """)
        };
    }

    /** How far a collecting Job looks around, in blocks per level of its JobBlock. */
    private static int reach(DeferredHolder<Job, Job> job) {
        return job.get().profile(ResourceCollectionProfile.class).orElseThrow().scanRadius(1);
    }

    private static FarmCurve farmCurve(String job) {
        return jobData(job, "farm_curve", FarmCurve.CODEC);
    }

    /** The numbers of a service Job, which its job file keeps under the Job's own name. */
    private static <T> T jobNumbers(String job, Codec<T> codec) {
        return jobData(job, job, codec);
    }

    private static <T> T jobData(String job, String key, Codec<T> codec) {
        JsonElement file = HandbookChapter.shippedData("civmod_jobs/" + job + ".json");
        return codec.parse(JsonOps.INSTANCE, file.getAsJsonObject().get(key)).getOrThrow();
    }

    /** The speed of a farm that fills the count of its JobBlock level, in percent of the usual speed. */
    private static long speedAtCap(FarmCurve curve, int jobBlockLevel) {
        return HandbookChapter.percent(curve.productivity(curve.cap(jobBlockLevel), jobBlockLevel));
    }

    private static ServiceAct act(List<ServiceAct> acts, ServiceAct.Kind kind) {
        return acts.stream().filter(act -> act.kind() == kind).findFirst().orElseThrow();
    }
}
