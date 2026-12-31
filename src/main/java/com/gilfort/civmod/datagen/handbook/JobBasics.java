package com.gilfort.civmod.datagen.handbook;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockSettlers;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Research;
import com.gilfort.civmod.job.Apprenticeship;
import com.gilfort.civmod.job.BiomeBonuses;
import com.gilfort.civmod.job.BookRules;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.job.Laborer;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.job.ToolEfficiency;
import com.gilfort.civmod.origin.Education;
import com.gilfort.civmod.settlement.Apprentices;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.TimeWindow;
import com.gilfort.civmod.settlement.WeekRules;
import com.mojang.serialization.JsonOps;

/** The pages of the core node of the Jobs map: what holds for every Job. */
final class JobBasics {

    private JobBasics() {
    }

    /**
     * @return the pages in reading order
     */
    static HandbookPage[] pages() {
        return Stream.of(assigning(), places(), skill(), research(), book(), apprentices(), upgrading(), stationTypes(), laborer(), biomes(), weeks(), routine())
                .flatMap(List::stream)
                .toArray(HandbookPage[]::new);
    }

    private static List<HandbookPage> assigning() {
        return List.of(
                new HandbookPage.Text("jobs", "Jobs", """
                        A settler does a Job at a JobBlock, and each JobBlock offers its own Jobs.

                        Hand them out with the Scroll of Assignment, as in Getting Started. A settler holds one Job per
                        JobBlock.
                        """),
                new HandbookPage.Text("several", "Several Jobs", """
                        One settler can have Jobs at several JobBlocks, with at most one mission Job and one guard Job.

                        It works the first Job on its list that has something to do. Open the Jobs tab of its window to
                        reorder or remove them.
                        """),
                new HandbookPage.Text("job_hours", "Hours of a Job", HandbookChapter.text("""
                        The clock button on a Job in the Jobs tab sets its hours, in whole hours from %s to %s.

                        Outside them the settler takes the next Job on its list, or helps as a Laborer. It finishes the
                        craft or pickup it is on first. Guard and mission Jobs have no hours, and hours never make a day
                        longer.
                        """,
                        HandbookChapter.clock(TimeWindow.ALL_DAY.start()), HandbookChapter.clock(TimeWindow.ALL_DAY.end()))),
                new HandbookPage.Text("job_hours_counter", "Counters with hours", """
                        A Clerk or Tavern Host with hours opens its counter only inside them.

                        Such a Pantry gives no food outside them, so a Tavern Host from 15:00 means no provisions there
                        in the morning. The Host still eats there, and other Pantries serve as usual.
                        """),
                new HandbookPage.Text("auto", "Automatic assignment", """
                        Each Job in the Workers tab of a JobBlock has a button for automatic assignment, off at first.

                        When it is on, settlers without a Job fill the free places at once and then every morning at
                        06:00. The most skilled go first.
                        """));
    }

    private static List<HandbookPage> places() {
        return List.of(
                new HandbookPage.Text("work_places", "Work places", HandbookChapter.text("""
                        With the scroll bound to a JobBlock, use it on a block the Job can work at, such as a log for the
                        Lumberjack. That adds a work place, up to %d per JobBlock.

                        Use it there again to remove it. A container first takes the two roles on the next page.
                        """,
                        SettlementBlock.MAX_WORK_POINTS)),
                new HandbookPage.Text("chests", "Tools and goods", """
                        Use the bound scroll on a chest to make it the collect inventory, where tools and materials come
                        from. Use it again to make it the drop-off for goods, and once more to clear it.

                        Without them the JobBlock's inventory does both. Some blocks, like the Clerk Block, differ.
                        """));
    }

    private static List<HandbookPage> skill() {
        SkillRules rules = HandbookChapter.skillRules();
        return List.of(
                new HandbookPage.Text("skill", "Skill", HandbookChapter.text("""
                        A settler has its own skill level in every Job, from 1 to %d.

                        Work earns EXP, more at a higher JobBlock. Level 2 takes %d EXP and each level after it %d more
                        (default). A talent for the Job adds %d %% EXP (default), each education level %d %%.
                        """,
                        SkillRules.MAX_LEVEL, rules.expToNext(1), rules.perLevel(), rules.talentBonusPercent(),
                        Education.EXP_PERCENT_PER_LEVEL)),
                new HandbookPage.Text("cap", "Skill cap", HandbookChapter.text("""
                        A JobBlock allows %d skill levels per block level, so %d at a new block and %d at level %d. At
                        that cap, further skill EXP is lost. Research and learning still get it.

                        A settler with more skill than that works at the cap. Unmet needs and a weak tool can lower the
                        level further.
                        """,
                        SettlementRules.SKILL_CAP_PER_LEVEL, SettlementRules.skillCap(1),
                        SettlementRules.skillCap(SettlementRules.MAX_LEVEL), SettlementRules.MAX_LEVEL)));
    }

    static Improvement shippedImprovement(String name) {
        return Improvement.CODEC.parse(JsonOps.INSTANCE, HandbookChapter.shippedData("civmod_improvements/" + name + ".json"))
                .getOrThrow();
    }

    private static List<HandbookPage> research() {
        Improvement quickWork = shippedImprovement("quick_work");
        Improvement careful = shippedImprovement("careful_hands");
        Improvement hearty = shippedImprovement("hearty_worker");
        Improvement brisk = shippedImprovement("brisk_step");
        List<Improvement.Tier> tiers = quickWork.tiers();
        return List.of(
                new HandbookPage.Text("research", "Research", HandbookChapter.text("""
                        In a job tab of a settler, click Research, then an improvement. Its EXP now goes into that
                        research instead of its skill. Click again to stop. A Researcher also advances it by studying;
                        the EXP for studying always goes to the Researcher skill.

                        Tiers cost %s EXP and need job skill %s (default). Until it has the skill, its EXP raises the skill.
                        """,
                        tiers.stream().map(tier -> String.valueOf(tier.cost())).collect(Collectors.joining(", ")),
                        tiers.stream().map(tier -> String.valueOf(tier.minSkill()))
                                .collect(Collectors.joining(", ")))),
                new HandbookPage.Text("quick_work", "Quick Work", HandbookChapter.text("""
                        A collecting or producing Job gets %d %% faster per tier (default).

                        While two or more loaded settlers of a settlement research the same tier for a Job, each is %d %%
                        faster at it. Improvements stay with a settler for life and count only while it works that Job.
                        """,
                        quickWork.percentPerTier(), Research.JOINT_BONUS_PERCENT)),
                new HandbookPage.Text("care_and_stride", "Care and Stride", HandbookChapter.text("""
                        Per tier (default):

                        Careful Hands: %d %% less wear on tools and weapons.
                        Hearty Worker: %d %% less hunger from work.
                        Brisk Step: %d %% faster walking, while that Job is the one being worked.
                        """,
                        careful.percentPerTier(), hearty.percentPerTier(), brisk.percentPerTier())));
    }

    private static List<HandbookPage> book() {
        BookRules rules = BookRules.merge(List.of(HandbookChapter.shippedData("civmod_knowledge_book/rules.json")));
        return List.of(
                new HandbookPage.Text("book", "Book of Knowledge", HandbookChapter.text("""
                        Craft it from a book and quill and your Scroll of Assignment. Click a settler with it: the settler
                        writes down every tier it has, in all Jobs. Click another settler with the written book to have it read.

                        Writing takes %d and reading %d hours of work at the settler's first JobBlock (default). The book stays
                        in its pockets. Take it back there; it can be read again.
                        """,
                        rules.writeTicks() / DayClock.HOUR_TICKS, rules.readTicks() / DayClock.HOUR_TICKS)),
                new HandbookPage.Text("learning", "Learning", HandbookChapter.text("""
                        The first time a settler is taught an improvement, it gets one tier at once. Every higher tier fills
                        while it works: skill EXP as usual, and the same EXP counts for the next tier at its full cost.

                        A tier it lacks the job skill for waits, the first one too. Knowledge for a Job it does not hold waits
                        until it takes that Job. A settler adds each new tier to the written books it carries.
                        """)));
    }

    private static List<HandbookPage> apprentices() {
        return List.of(
                new HandbookPage.Text("apprentices", "Apprentices", HandbookChapter.text("""
                        A JobBlock has one apprentice place from level %d and two from level %d, on top of its normal places.

                        Click a settler with the bound scroll, then "Apprentice places". The master is the most skilled settler
                        in that Job there who can still teach it something. An apprentice does no work there and slows its
                        master's collecting or producing by %d %%.
                        """,
                        SettlementRules.FIRST_APPRENTICE_LEVEL, SettlementRules.SECOND_APPRENTICE_LEVEL,
                        Apprentices.MASTER_SLOWDOWN_PERCENT)),
                new HandbookPage.Text("apprenticeship", "Apprenticeship", HandbookChapter.text("""
                        It gets %d %% of the EXP its master earns, and %d %% while the master is at level %d.

                        It learns like a reader: one tier at once, once per improvement, higher ones with that EXP. It leaves the
                        place once nobody there can teach it more. Automatic assignment fills these places last.
                        """,
                        Apprenticeship.EXP_PERCENT, Apprenticeship.MASTERED_EXP_PERCENT, SkillRules.MAX_LEVEL)));
    }

    private static List<HandbookPage> upgrading() {
        return List.of(
                new HandbookPage.Text("upgrade", "Upgrading", HandbookChapter.text("""
                        Use a JobBlock Upgrade on a JobBlock to raise it one level, up to level %d.

                        First a settler with a Job there must reach the block's skill cap. The Center Block needs no one.
                        Only a member of the settlement can upgrade a block.

                        You craft each Upgrade around your scroll and keep the scroll.
                        """,
                        SettlementRules.MAX_LEVEL)),
                new HandbookPage.Recipes("upgrade_recipes_low", CivMod.id("job_block_upgrade_2"),
                        CivMod.id("job_block_upgrade_3")),
                new HandbookPage.Recipes("upgrade_recipes_high", CivMod.id("job_block_upgrade_4"),
                        CivMod.id("job_block_upgrade_5")),
                new HandbookPage.Text("levels", "What a level gives", HandbookChapter.text("""
                        - a skill cap %d higher
                        - %d blocks more reach to connect other blocks (not the Center Block)
                        - a wider search area for collecting Jobs
                        - one more Station Type slot, where there are any
                        - at some JobBlocks, room for more settlers
                        """,
                        SettlementRules.SKILL_CAP_PER_LEVEL, SettlementRules.JOIN_RADIUS_PER_LEVEL)));
    }

    private static List<HandbookPage> stationTypes() {
        return List.of(
                new HandbookPage.Text("station_types", "Station Types", """
                        A JobBlock with Specializations has a Station Types tab. Put an unlock item into a slot and the
                        block offers that Specialization too. One slot is open per JobBlock level.

                        The item is used up. Another one put into a filled slot replaces it.
                        """),
                new HandbookPage.Text("stations", "Stations in the world", """
                        An unlock item is no work station. A Specialization that works at a station still needs one
                        placed in the world.

                        If you replace a Specialization, its settlers go back to the Base Job. One who has that Job
                        elsewhere leaves the block.
                        """));
    }

    private static List<HandbookPage> laborer() {
        return List.of(new HandbookPage.Text("laborer", "The Laborer", HandbookChapter.text("""
                A settler with no Job, or with nothing to do in its Jobs, works as a Laborer; one that is only an
                apprentice does not. It helps at a collecting JobBlock, such as the Lumberjack Block, at %d %% of the usual speed.

                A block takes up to %d Laborers (default). Blocks without a worker come first.
                """,
                HandbookChapter.percent(Laborer.SPEED), JobBlockSettlers.DEFAULT_LABORERS)));
    }

    private static List<HandbookPage> biomes() {
        return List.of(
                new HandbookPage.Text("lumberjack_biomes", "Biome bonuses", HandbookChapter.text("""
                        The biome of the work place can help. For a Lumberjack (default):

                        - forests: %d %% faster
                        - jungles: %d %% chance of double jungle logs
                        - dark forest: %d %% for double dark oak logs
                        - old growth taiga: %d %% for double spruce logs
                        """,
                        faster("lumberjack_forests"), doubled("lumberjack_jungles"), doubled("lumberjack_dark_forest"),
                        doubled("lumberjack_old_growth_taigas"))),
                new HandbookPage.Text("miner_biomes", "Miner bonuses", HandbookChapter.text("""
                        For a Miner (default):

                        - mountains: ore %d %% more likely
                        - deep dark: ore %d %% more likely
                        - badlands: %d %% chance of double raw gold
                        - dripstone caves: %d %% for double raw copper
                        """,
                        rarer("miner_mountains"), rarer("miner_deep_dark"), doubled("miner_badlands"),
                        doubled("miner_dripstone_caves"))),
                new HandbookPage.Text("fisherman_biomes", "Fisherman bonuses", HandbookChapter.text("""
                        For a Fisherman (default):

                        - rivers: %d %% faster
                        - oceans: treasure %d %% more likely
                        - cold biomes: %d %% chance of double salmon
                        """,
                        faster("fisherman_rivers"), rarer("fisherman_oceans"), doubled("fisherman_cold"))));
    }

    private static List<HandbookPage> weeks() {
        WeekRules rules = WeekRules.merge(List.of(HandbookChapter.shippedData("civmod_weeks/rules.json")));
        return List.of(
                new HandbookPage.Text("weeks", "Good and bad weeks", HandbookChapter.text("""
                        Lumberjack, Gatherer, Plantation Farmer, Veggy Farmer, Beekeeper, Fisherman and Animal Farmer
                        have good and bad weeks, each Job its own (default).

                        A week lasts %d to %d days and starts at 06:00. The next one starts %d to %d days after it
                        ends, the first as long after the founding.
                        """,
                        rules.minDays(), rules.maxDays(), rules.minInterval(), rules.maxInterval())),
                new HandbookPage.Text("week_yield", "What a week does", HandbookChapter.text("""
                        In a good week each gathered stack has a %d %% chance to be doubled, in a bad week a %d %% chance
                        to be lost. It adds to the biome bonus. Recipes are not touched.

                        %d %% of the weeks are good (default). The Settlement Chronicle writes each one down.
                        """,
                        HandbookChapter.percent(rules.doubleChance()), HandbookChapter.percent(rules.lossChance()),
                        HandbookChapter.percent(rules.goodShare()))),
                new HandbookPage.Text("week_news", "Hearing of a week", """
                        At 06:00 on its first day the settler of that Job with the highest level tells the members of the
                        settlement in chat. Without a settler in the Job there is no message, and the end of a week is not
                        announced.

                        The Settlement tab of the Administrator window lists the running weeks with their days left.
                        """));
    }

    private static List<HandbookPage> routine() {
        return List.of(
                new HandbookPage.Text("breaks", "Breaks and tools", HandbookChapter.text("""
                        Settlers take breaks of %d to %d seconds. After a minute of work the chance is %d %%, and it
                        rises every minute. After a break they work at least %d minutes (default).

                        A collecting tool loses %s durability per resource (default).
                        """,
                        CivModConfig.BREAK_MIN_SECONDS.getDefault(), CivModConfig.BREAK_MAX_SECONDS.getDefault(),
                        CivModConfig.BREAK_CHANCE_PERCENT.getDefault(), CivModConfig.BREAK_FREE_MINUTES.getDefault(),
                        HandbookChapter.number(CivModConfig.TOOL_WEAR_MULTIPLIER.getDefault()))),
                new HandbookPage.Text("efficiency", "Efficiency", HandbookChapter.text("""
                        Efficiency on a collecting tool adds %d %% work speed per level, at every skill.

                        Of two tools of one tier a settler takes the one with the higher Efficiency. Guard weapons get
                        nothing from it.
                        """,
                        HandbookChapter.percent(ToolEfficiency.SPEED_PER_LEVEL))),
                new HandbookPage.Text("away", "While you are away", HandbookChapter.text("""
                        Settlers in an unloaded area make up the missed work when it loads again: up to %d in-game days,
                        at %d %% of the usual output (default).
                        """,
                        CivModConfig.CATCH_UP_MAX_DAYS.getDefault(),
                        HandbookChapter.percent(CivModConfig.CATCH_UP_MULTIPLIER.getDefault()))));
    }

    private static long faster(String bonus) {
        return HandbookChapter.percent(biomeBonus(bonus).speed().orElseThrow() - 1);
    }

    private static long rarer(String bonus) {
        return HandbookChapter.percent(biomeBonus(bonus).rareChance().orElseThrow() - 1);
    }

    private static long doubled(String bonus) {
        return HandbookChapter.percent(biomeBonus(bonus).doubleDrop().getFirst().chance());
    }

    private static BiomeBonuses.BonusFile biomeBonus(String name) {
        return BiomeBonuses.parse(HandbookChapter.shippedData("civmod_biome_bonuses/" + name + ".json")).getOrThrow();
    }
}
