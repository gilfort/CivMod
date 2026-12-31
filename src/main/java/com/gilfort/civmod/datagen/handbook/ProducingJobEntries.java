package com.gilfort.civmod.datagen.handbook;

import java.util.List;

import com.gilfort.civmod.datagen.FloristRecipes;
import com.gilfort.civmod.job.CompostPoints;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.ProducingLoop;
import com.gilfort.civmod.job.StationExtra;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.mastery.MasteryRules;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DomainRule;
import com.gilfort.civmod.settlement.Fuels;
import com.gilfort.civmod.settlement.Patterns;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.world.item.Items;

/**
 * The Jobs map entries of the Craftsperson and Smelter families (#446).
 * <p>
 * Map area: below the core node, rows 2 to 10, columns -10 to 10. One node per Job with the Job's id as entry id. A
 * Base Job takes {@code withParent(core)}, a Specialization takes its Base Job as parent. The Craftsperson's
 * Specializations stand in three staggered rows on the left, the Smelter's two on the right.
 */
final class ProducingJobEntries {

    private ProducingJobEntries() {
    }

    /**
     * @param jobs the Jobs map
     * @param core its core node
     */
    static void add(JobsChapter jobs, BookEntryModel core) {
        BookEntryModel craftsperson = jobs.node("craftsperson", "Craftsperson", ModItems.CRAFTSPERSON_BLOCK.get(), craftspersonPages())
                .withLocation(-4, 2).withParent(core);
        BookEntryModel smelter = jobs.node("smelter", "Smelter", ModItems.SMELTER_BLOCK.get(), smelterPages())
                .withLocation(6, 2).withParent(core);
        materialSpecializations(jobs, craftsperson);
        goodsSpecializations(jobs, craftsperson);
        liquidSpecializations(jobs, craftsperson);
        gatheredSpecializations(jobs, craftsperson);
        smelterSpecializations(jobs, smelter);
        // Added last, so the sort numbers of the entries above stay.
        EnchanterEntry.add(jobs, craftsperson);
    }

    private static HandbookPage[] craftspersonPages() {
        MasteryRules mastery = MasteryRules.merge(List.of(HandbookChapter.shippedData("civmod_mastery/rules.json")));
        return new HandbookPage[] {
                craftspersonAbout(),
                craftspersonNeeds(),
                craftspersonOrders(),
                patternsPage(),
                checkmarksPage(),
                domainsPage(),
                masteryPage(mastery),
                masteryHitsPage(mastery) };
    }

    private static HandbookPage.Text craftspersonAbout() {
        return new HandbookPage.Text("about", "Craftsperson", HandbookChapter.text("""
                The Craftsperson works at a crafting table. It takes every crafting recipe, but works slowly.

                The Craftsperson Block has %s, shared with its Specializations.
                """,
                places("craftsperson")));
    }

    private static HandbookPage.Text craftspersonNeeds() {
        return new HandbookPage.Text("needs", "What it needs", HandbookChapter.text("""
                - a crafting table inside the settlement, up to %d blocks from its JobBlock and %d up or down,
                or one marked with the scroll
                - patterns that say what to make
                - materials in its collect inventory or the Clerk's storage
                """,
                ProducingLoop.STATION_RADIUS, ProducingLoop.STATION_HEIGHT));
    }

    private static HandbookPage.Text craftspersonOrders() {
        return new HandbookPage.Text("orders", "Orders", """
                It fills orders from a Clerk (see Logistics), and the goods go to that Clerk. Missing parts, such
                as sticks, it makes from its own checked patterns.

                With no order open, patterns set to Always produce take turns.
                """);
    }

    private static HandbookPage.Text patternsPage() {
        return new HandbookPage.Text("patterns", "Patterns", HandbookChapter.text("""
                In the Patterns tab, click a slot while holding the item you want. This recipe pattern takes
                whatever the recipe accepts, such as any planks.

                Change an input yourself for an exact pattern, which uses only those items.

                Each Job has its own %d slots.
                """,
                Pattern.SLOTS));
    }

    private static HandbookPage.Text checkmarksPage() {
        return new HandbookPage.Text("checkmarks", "Checkmarks", HandbookChapter.text("""
                Only checked patterns are made. Right-click one to check or uncheck it.

                You get %d checkmarks and 1 more per %d skill levels of your best settler in that Job at the
                block. If the limit drops, the last checkmarks come off.
                """,
                Patterns.BASE_CHECKMARKS, Patterns.LEVELS_PER_CHECKMARK));
    }

    private static HandbookPage.Text domainsPage() {
        return new HandbookPage.Text("domains", "Specializations", HandbookChapter.text("""
                A Specialization takes only patterns of its field: the result belongs to it, or at least %d %% of
                the ingredients do (default).

                Some know recipes that you cannot craft. These sit locked in the first slots, already checked,
                and use no checkmark.
                """,
                HandbookChapter.percent(DomainRule.DEFAULT_INPUT_SHARE)));
    }

    private static HandbookPage.Text masteryPage(MasteryRules mastery) {
        return new HandbookPage.Text("mastery", "Mastery", HandbookChapter.text("""
                A Specialization sometimes gets a hit, a lucky bonus on a craft. The plain Craftsperson never
                does.

                The chance is %s %% per skill level, up to %d %%. After a hit it rolls again, up to %d hits per
                craft (default).
                """,
                HandbookChapter.number(mastery.chancePerLevel() * 100),
                HandbookChapter.percent(mastery.maxChance()), mastery.maxHits()));
    }

    private static HandbookPage.Text masteryHitsPage(MasteryRules mastery) {
        return new HandbookPage.Text("mastery_hits", "What a hit gives", HandbookChapter.text("""
                - gear: a masterwork, one bonus per hit
                - %d ingredients or more: %d %% are saved per hit, at least %d (default)
                - fewer: the output once more per hit

                Recipes you can undo, like ingots into blocks, save and add nothing. Sifter and Florist have no
                Mastery.
                """,
                mastery.savingMinIngredients(), HandbookChapter.percent(mastery.savingShare()),
                mastery.savingMinimum()));
    }

    private static HandbookPage[] smelterPages() {
        JsonArray furnaces = HandbookChapter.shippedData("civmod_jobs/smelter.json").getAsJsonObject()
                .getAsJsonArray("parallel_stations");
        return new HandbookPage[] {
                new HandbookPage.Text("about", "Smelter", HandbookChapter.text("""
                        The Smelter makes whatever a furnace can. In the Patterns tab, click a slot while holding the
                        item you want. It fills Clerk orders and Always produce patterns.

                        The Smelter Block has %s, shared with Cook and Founder.
                        """,
                        places("smelter"))),
                new HandbookPage.Text("furnaces", "Furnaces", HandbookChapter.text("""
                        It needs a furnace inside the settlement, up to %d blocks from its JobBlock, or one marked with
                        the scroll. It runs %d furnace at once on a new block, %d at level %d (default).

                        The goods stay with the settler while the furnace lights up. A furnace you are using is left
                        alone.
                        """,
                        ProducingLoop.STATION_RADIUS, furnaces.get(0).getAsInt(),
                        furnaces.get(furnaces.size() - 1).getAsInt(), furnaces.size())),
                new HandbookPage.Text("fuel", "Fuel", HandbookChapter.text("""
                        The Fuel tab lists up to %d fuels by priority, coal and charcoal at first. Listing one uses up nothing.

                        The first listed fuel in stock is burnt. Without a listed fuel nothing is smelted. A furnace
                        keeps the heat that is left over.
                        """,
                        Fuels.SLOTS)) };
    }

    private static void materialSpecializations(JobsChapter jobs, BookEntryModel craftsperson) {
        jobs.node("carpenter", "Carpenter", Items.STRIPPED_OAK_LOG, about("Carpenter",
                "Crafts wooden things such as doors, fences, chests and boats, but no tools.",
                "unlock: stripped oak log",
                "station: crafting table",
                fasterThanCraftsperson("carpenter")))
                .withLocation(-9, 4).withParent(craftsperson);
        jobs.node("stonemason", "Stonemason", Items.STONECUTTER, about("Stonemason",
                "Cuts and crafts stone blocks.",
                "unlock: stonecutter",
                "station: stonecutter, and a crafting table for crafted recipes",
                fasterNear("stonemason", "a grindstone")))
                .withLocation(-7, 4).withParent(craftsperson);
        jobs.node("smith", "Smith", Items.SMITHING_TABLE, about("Smith",
                "Crafts metal goods such as tools, armour and rails, and does smithing table work like netherite upgrades.",
                "unlock: smithing table",
                "station: smithing table",
                fasterNear("smith", "an anvil")))
                .withLocation(-5, 4).withParent(craftsperson);
        jobs.node("mechanic", "Mechanic", Items.CRAFTER, about("Mechanic",
                "Crafts redstone parts such as repeaters, pistons and hoppers.",
                "unlock: Crafter",
                "station: Crafter",
                fasterThanCraftsperson("mechanic")))
                .withLocation(-3, 4).withParent(craftsperson);
    }

    private static void goodsSpecializations(JobsChapter jobs, BookEntryModel craftsperson) {
        jobs.node("fletcher", "Fletcher", Items.FLETCHING_TABLE, about("Fletcher",
                "Crafts arrows, bows, crossbows and fishing rods. Gets flint from gravel, and string from wool with shears.",
                "unlock: fletching table",
                "station: fletching table",
                fasterNear("fletcher", "a target")))
                .withLocation(-1, 4).withParent(craftsperson);
        jobs.node("tailor", "Tailor", Items.WOOL.white(), about("Tailor",
                "Crafts wool and leather goods and sews the cloth sets settlers wear, in the colour of the wool used most.",
                "unlock: white wool",
                "station: crafting table",
                fasterNear("tailor", "a loom")))
                .withLocation(1, 4).withParent(craftsperson);
        jobs.node("dyer", "Dyer", Items.LOOM, about("Dyer",
                "Makes dyes and colours things such as wool and beds. Washes dyed wool white at a water cauldron.",
                "unlock: loom",
                "station: loom",
                fasterNear("dyer", "a water cauldron")))
                .withLocation(-8, 6).withParent(craftsperson);
        jobs.node("baker", "Baker", Items.HAY_BLOCK, about("Baker",
                "Crafts food such as bread, cake and cookies. Cooking over heat is the Cook's work.",
                "unlock: hay bale",
                "station: crafting table",
                fasterNear("baker", "a furnace")),
                new HandbookPage.Text("feed", "Animal Feed", """
                        A pattern for Animal Feed takes three different of wheat, carrot, potato, beetroot and wheat \
                        seeds. A pattern made from the output takes wheat, carrot and potato.

                        With a furnace nearby the Baker is faster than a Craftsperson and gets the request first. A \
                        Craftsperson makes it too, and you can craft it yourself.
                        """),
                new HandbookPage.Recipes("feed_recipe", ModItems.ANIMAL_FEED.getId()))
                .withLocation(-6, 6).withParent(craftsperson);
        jobs.node("printer", "Printer", Items.LECTERN, about("Printer",
                "Crafts paper, books, bookshelves and lecterns.",
                "unlock: lectern",
                "station: crafting table",
                fasterThanCraftsperson("printer")))
                .withLocation(-4, 6).withParent(craftsperson);
    }

    private static void liquidSpecializations(JobsChapter jobs, BookEntryModel craftsperson) {
        jobs.node("brewer", "Brewer", Items.BARREL, about("Brewer",
                "Brews beer, the Tavern's drink, from wheat, a water bucket and glass bottles. It knows no other recipe.",
                "unlock: barrel",
                "station: barrel"))
                .withLocation(-2, 6).withParent(craftsperson);
        jobs.node("alchemist", "Alchemist", Items.BREWING_STAND, about("Alchemist",
                "Brews the potions you set as patterns. The stand needs no blaze powder. Water bottles come from you or a Bottler.",
                "unlock: brewing stand",
                "station: brewing stand"))
                .withLocation(0, 6).withParent(craftsperson);
        jobs.node("bottler", "Bottler", Items.CAULDRON, about("Bottler",
                "Fills buckets and bottles with water, buckets with lava, and bottles with dragon's breath. It knows only its own recipes.",
                "unlock: cauldron",
                "water: water cauldron",
                "lava: lava cauldron, left empty",
                "breath: dragon egg"))
                .withLocation(-5, 8).withParent(craftsperson);
        jobs.node("concrete_mixer", "Concrete Mixer", Items.WATER_BUCKET, about("Concrete Mixer",
                "Turns concrete powder into concrete. The cauldron keeps its water. It knows only its own recipes.",
                "unlock: water bucket",
                "station: water cauldron"))
                .withLocation(-3, 8).withParent(craftsperson);
    }

    private static void gatheredSpecializations(JobsChapter jobs, BookEntryModel craftsperson) {
        jobs.node("crusher", "Crusher", Items.GRINDSTONE, about("Crusher",
                "Breaks blocks down: stone to cobblestone, gravel to sand, glowstone to dust and more. It knows only its own recipes.",
                "unlock: grindstone",
                "station: grindstone"))
                .withLocation(-7, 8).withParent(craftsperson);
        jobs.node("sifter", "Sifter", Items.HOPPER, about("Sifter",
                "Sifts gravel, sand and red sand. Each block gives one random find.",
                "unlock: hopper",
                "station: hopper",
                "tool: shovel"),
                new HandbookPage.Text("finds", "Finds", HandbookChapter.text("""
                        The Sifter takes no orders, so set its patterns to Always produce.

                        Better finds join the draw at skill %s (default).
                        """,
                        sifterLevels())))
                .withLocation(-1, 8).withParent(craftsperson);
        jobs.node("composter", "Composter", Items.COMPOSTER, about("Composter",
                HandbookChapter.text("Turns anything compostable into bone meal. Items give points as in a composter, and %d points"
                        + " make one bone meal.", CompostPoints.POINTS_PER_BONE_MEAL),
                "unlock: composter",
                "station: composter",
                "tool: hoe"))
                .withLocation(1, 8).withParent(craftsperson);
        jobs.node("florist", "Florist", Items.FLOWER_POT, about("Florist",
                "Grows more flowers from one flower and one bone meal.",
                "unlock: flower pot",
                "station: flower pot"),
                new HandbookPage.Text("results", "Results", HandbookChapter.text("""
                        Each try ends one of four ways (default):

                        - %d %%: two of the flower
                        - %d %%: the flower and another kind
                        - %d %%: just the flower
                        - %d %%: nothing

                        The Florist takes no orders, so set its patterns to Always produce.
                        """,
                        FloristRecipes.DOUBLE_PERCENT, FloristRecipes.DIFFERENT_PERCENT, FloristRecipes.COMES_BACK_PERCENT,
                        FloristRecipes.LOST_PERCENT)))
                .withLocation(2, 6).withParent(craftsperson);
    }

    private static void smelterSpecializations(JobsChapter jobs, BookEntryModel smelter) {
        jobs.node("cook", "Cook", Items.SMOKER, about("Cook",
                "Cooks food in smokers, twice as fast as a furnace. Runs several at once and burns the block's fuel."
                        + " A Mastery hit gives more food.",
                "unlock: smoker",
                "station: smoker"))
                .withLocation(5, 4).withParent(smelter);
        jobs.node("founder", "Founder", Items.BLAST_FURNACE, about("Founder",
                "Smelts ores and metal in blast furnaces, twice as fast as a furnace. Runs several at once and burns the"
                        + " block's fuel. A Mastery hit can add results.",
                "unlock: blast furnace",
                "station: blast furnace"))
                .withLocation(7, 4).withParent(smelter);
    }

    /** The first page of a Specialization: what it does, then one line per thing it needs. */
    private static HandbookPage.Text about(String title, String does, String... needs) {
        return new HandbookPage.Text("about", title, does + "\n\n- " + String.join("\n- ", needs) + "\n");
    }

    private static String places(String baseJob) {
        List<Integer> settlers = HandbookChapter.settlersPerLevel(baseJob);
        return HandbookChapter.text("places for %d settler at level 1 and %d at level %d (default)",
                settlers.getFirst(), settlers.getLast(), settlers.size());
    }

    private static String fasterThanCraftsperson(String job) {
        return HandbookChapter.text("%d times as fast as a Craftsperson (default)",
                Math.round(jobFactor(HandbookChapter.jobBalancing(job))
                        / jobFactor(HandbookChapter.jobBalancing("craftsperson"))));
    }

    private static String fasterNear(String job, String block) {
        JobBalancing balancing = HandbookChapter.jobBalancing(job);
        StationExtra extra = balancing.stationExtras().orElseThrow().getFirst();
        return HandbookChapter.text("%d times as fast with %s up to %d blocks from the station (default)",
                Math.round(extra.jobFactor() / jobFactor(balancing)), block, extra.radius());
    }

    private static double jobFactor(JobBalancing balancing) {
        return balancing.jobFactor().orElseThrow();
    }

    /** The skill levels above 1 at which the Sifter's pool gains finds, as "21, 41 and 61". */
    private static String sifterLevels() {
        List<String> levels = HandbookChapter.shippedData("civmod_drop_pools/sifter.json").getAsJsonObject()
                .getAsJsonArray("outcomes").asList().stream()
                .map(JsonElement::getAsJsonObject)
                .map(outcome -> outcome.get("min_level").getAsInt())
                .filter(level -> level > 1)
                .distinct()
                .sorted()
                .map(String::valueOf)
                .toList();
        return String.join(", ", levels.subList(0, levels.size() - 1)) + " and " + levels.getLast();
    }
}
