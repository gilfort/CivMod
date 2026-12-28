package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.OfferProvider;
import com.gilfort.civmod.api.ProducingProfile;
import com.gilfort.civmod.api.TableOffer;
import com.gilfort.civmod.api.TableOfferProvider;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.enchanting.BookPrice;
import com.gilfort.civmod.enchanting.TableOffers;
import com.gilfort.civmod.enchanting.VanillaOffers;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.menu.BooksTab;
import com.gilfort.civmod.menu.BooksTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.PatternsTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.BookSwitch;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Enchanter's books (#510, spec #503, vault {@code Jobs/Enchanter.md}): the unlock, the price, the rebuilt
 * vanilla offers, the book making at the enchanting table with a fixed offer, the cap, the switch, the thought bubble, the
 * Sub-Request for plain books and the Books tab. Offers are fixed with {@link TableOffers#use}, so the tests do not depend
 * on a random roll.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EnchanterGameTests {

    /** Plenty of work time of the previous workday for a few books at job factor 0.3. */
    static final long WORK_TICKS = 6000L;
    /** The nugget carries 20 points (rules.json), so 3 nuggets pay a level 8 offer's 57 points. */
    private static final int LEVEL_EIGHT_NUGGETS = 3;
    private static final String REFUSED_KEY = "civmod.ownership.refused";

    private EnchanterGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "enchanter_unlock", EnchanterGameTests::unlock);
            TestFunctions.register(helper, "enchanter_book_price", EnchanterGameTests::bookPrice);
            TestFunctions.register(helper, "enchanter_skill_discount", EnchanterGameTests::skillDiscount);
            TestFunctions.register(helper, "enchanter_catch_up_mean_price", EnchanterGameTests::catchUpMeanPrice);
            TestFunctions.register(helper, "enchanter_vanilla_offers", EnchanterGameTests::vanillaOffers);
            TestFunctions.register(helper, "enchanter_makes_book", EnchanterGameTests::makesBook);
            TestFunctions.register(helper, "enchanter_book_cap", EnchanterGameTests::bookCap);
            TestFunctions.register(helper, "enchanter_switch_off", EnchanterGameTests::switchOff);
            TestFunctions.register(helper, "enchanter_missing_xp", EnchanterGameTests::missingXp);
            TestFunctions.register(helper, "enchanter_no_table", EnchanterGameTests::noTable);
            TestFunctions.register(helper, "enchanter_plain_book_sub_request", EnchanterGameTests::plainBookSubRequest);
            TestFunctions.register(helper, "enchanter_books_tab", EnchanterGameTests::booksTab);
            TestFunctions.register(helper, "enchanter_addon_offers", EnchanterGameTests::addonOffers);
            TestFunctions.register(helper, "enchanter_addon_other_table", EnchanterGameTests::addonOtherTable);
            TestFunctions.register(helper, "enchanter_addon_registry", EnchanterGameTests::addonRegistry);
        });
    }

    static Job enchanter() {
        return ModJobs.ENCHANTER.get();
    }

    /** The offer of a level that enchants a book with Sharpness II (no real table rolls this; the tests only need something to count). */
    private static TableOffer offer(ServerLevel level, int offered) {
        return new TableOffer(offered, List.of(new EnchantmentInstance(
                level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 2)));
    }

    /** A provider whose slots offer the given levels (the last one is the topmost), and which remembers the seeds it was asked with. */
    static OfferProvider fixed(List<Long> seeds, int... levels) {
        return (level, table, seed) -> {
            seeds.add(seed);
            List<TableOffer> offers = new ArrayList<>();
            for (int offered : levels) {
                offers.add(offered == 0 ? new TableOffer(0, List.of()) : offer(level, offered));
            }
            return offers;
        };
    }

    /** The enchantments a {@link #distinct} provider hands out in turn; a book made from one never equals the next, so nothing is combined. */
    private static final List<ResourceKey<Enchantment>> DISTINCT = List.of(Enchantments.PROTECTION, Enchantments.UNBREAKING, Enchantments.EFFICIENCY,
            Enchantments.POWER, Enchantments.FORTUNE, Enchantments.SHARPNESS);

    /**
     * A provider whose topmost slot offers level {@code top} with a rank 2 enchantment that is another one for every new seed (and
     * the same one for a seed it has seen), so books made from different seeds are not equal and the Enchanter combines none.
     */
    static OfferProvider distinct(List<Long> asked, int top) {
        List<Long> seen = new ArrayList<>();
        return (level, table, seed) -> {
            asked.add(seed);
            if (!seen.contains(seed)) {
                seen.add(seed);
            }
            ResourceKey<Enchantment> key = DISTINCT.get(seen.indexOf(seed) % DISTINCT.size());
            return List.of(new TableOffer(0, List.of()), new TableOffer(0, List.of()), new TableOffer(top, List.of(new EnchantmentInstance(
                    level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key), 2))));
        };
    }

    /** A Craftsperson JobBlock at level 2 with the Enchanter unlocked by a bookshelf, and an enchanting table next to it. */
    static BlockPos workshop(GameTestHelper helper, BlockPos relative, boolean withTable) {
        BlockPos pos = CraftspersonGameTests.craftsperson(helper, relative);
        StationTypeGameTests.setLevel(helper, relative, 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, pos, 1, Items.BOOKSHELF), "A bookshelf unlocks the Enchanter");
        if (withTable) {
            helper.setBlock(new BlockPos(3, 1, 5), Blocks.ENCHANTING_TABLE);
        }
        return pos;
    }

    record Setup(BlockPos clerk, SettlementData data, Settlement settlement) {
    }

    /** A working Clerk whose storage holds the items. */
    static Setup setup(GameTestHelper helper, List<ItemStack> stock) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        for (int i = 0; i < stock.size(); i++) {
            chest.setItem(i, stock.get(i).copy());
        }
        return new Setup(clerk, data, settlement);
    }

    /** A settler working the Enchanter at the JobBlock. */
    static Settler worker(GameTestHelper helper, Setup setup, BlockPos jobBlock, BlockPos at, String name, Job job) {
        Settler settler = ClerkGameTests.settler(helper, at, setup.data(), setup.settlement());
        settler.setCustomName(Component.literal(name));
        settler.getFood().setMorningDay(Math.floorDiv(helper.getLevel().getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(setup.data(), jobBlock, settler.getUUID(), name, setup.settlement().id(), List.of(), job)
                == JobAssignments.AssignResult.OK, name + " assigned");
        settler.addJob(new SettlerJob(job, jobBlock));
        return settler;
    }

    static Settler enchanterAt(GameTestHelper helper, Setup setup, BlockPos jobBlock) {
        Settler settler = worker(helper, setup, jobBlock, new BlockPos(2, 1, 7), "Edda", enchanter());
        // An Enchanter of a high tier would fetch a book of the store for itself: these tests count the books.
        LuxuryGameTests.satisfy(settler);
        return settler;
    }

    static int count(ServerLevel level, BlockPos clerk, Predicate<ItemStack> kind) {
        return ClerkStorage.stock(level, clerk, true).count(kind);
    }

    static int count(ServerLevel level, BlockPos clerk, Item item) {
        return count(level, clerk, stack -> stack.is(item));
    }

    static void cleanUp(Setup setup, Settler settler) {
        TableOffers.useVanilla();
        TestAssignments.unassign(setup.data(), setup.clerk());
        settler.discard();
    }

    /** Runs the body with the Enchanter's job file replaced by a book cap. */
    static void withCap(int cap, Runnable body) {
        Map<Job, JobBalancing> before = new HashMap<>();
        ModJobs.REGISTRY.stream().forEach(job -> before.put(job, JobBalancing.of(job)));
        try {
            Map<Job, JobBalancing> loaded = new HashMap<>(before);
            loaded.put(enchanter(), JobBalancing.merge(List.<JsonElement>of(JsonParser.parseString(
                    "{\"job_factor\": 0.3, \"base_exp\": 2, \"enchanter\": {\"book_cap\": " + cap + "}}"))));
            JobBalancing.install(loaded);
            body.run();
        } finally {
            JobBalancing.install(before);
        }
    }

    // ---------------------------------------------------------------- unlock and datapack

    /**
     * The Enchanter is a Specialization of the Craftsperson on the same JobBlock, unlocked with a bookshelf; its station is the
     * enchanting table; the datapack file gives the EXP and speed values and the cap; the JobBlock window gets the Books tab
     * (and no Patterns tab for the Enchanter) once it is unlocked.
     */
    private static void unlock(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Job job = enchanter();
        helper.assertTrue(job.parent().filter(parent -> parent == CraftspersonGameTests.craftJob()).isPresent(), "A Specialization of the Craftsperson");
        helper.assertTrue(job.unlockItem().filter(item -> item == Items.BOOKSHELF).isPresent(), "Unlocked with a bookshelf");
        ProducingProfile profile = job.profile(ProducingProfile.class).orElseThrow();
        helper.assertTrue(Blocks.ENCHANTING_TABLE.defaultBlockState().is(profile.station(RecipeType.CRAFTING)), "The station is the enchanting table");
        helper.assertFalse(Blocks.CRAFTING_TABLE.defaultBlockState().is(profile.station(RecipeType.CRAFTING)), "Not the crafting table");
        helper.assertTrue(profile.ownStep().isPresent() && !profile.craftsFromPatterns(), "It works its own step, not patterns");
        helper.assertTrue(job.jobFactor() == 0.3 && job.baseExp() == 2, "Datapack values: " + job.jobFactor() + " / " + job.baseExp());

        BlockPos relative = new BlockPos(1, 1, 1);
        BlockPos pos = CraftspersonGameTests.craftsperson(helper, relative);
        StationTypeGameTests.setLevel(helper, relative, 2);
        OwnershipPlayer player = OwnershipPlayer.of(helper, "builder");
        JobBlockMenu before = open(level, pos, player);
        before.broadcastChanges();
        helper.assertTrue(before.tab(BooksTab.class).map(tab -> !tab.shown()).orElse(true), "No Books tab before the unlock");
        helper.assertTrue(StationTypeGameTests.unlock(helper, pos, 1, Items.BOOKSHELF), "Unlocked");
        JobBlockMenu menu = open(level, pos, player);
        menu.broadcastChanges();
        helper.assertTrue(menu.tab(BooksTab.class).filter(BooksTab::shown).isPresent(), "The Books tab is shown after the unlock");
        helper.assertTrue(PatternsTab.of(menu, enchanter()).isEmpty() || !PatternsTab.of(menu, enchanter()).get().shown(), "No Patterns tab of the Enchanter");
        helper.succeed();
    }

    // ---------------------------------------------------------------- price

    /** Vanilla XP points of 3 levels counted down from the offered level; below level 3 the levels are counted down to 0. */
    private static void bookPrice(GameTestHelper helper) {
        int[][] expected = {{8, 57}, {14, 93}, {18, 126}, {30, 306}, {1, 7}, {2, 16}, {3, 27}};
        for (int[] row : expected) {
            helper.assertTrue(BookPrice.points(row[0]) == row[1], "Level " + row[0] + " costs " + row[1] + ", not " + BookPrice.points(row[0]));
        }
        helper.succeed();
    }

    /**
     * The skill discount of a book (#511): 0.75 % per level in a roll that succeeds in 65 % of the cases. At skill 100 a book
     * of 306 points costs 77 in a success and 306 otherwise, the mean is 157; a seed rolls the same price every time; the price
     * is rounded up and at least 1; no skill means no discount.
     */
    private static void skillDiscount(GameTestHelper helper) {
        helper.assertTrue(BookPrice.discounted(306, 100) == 77, "Success at skill 100: " + BookPrice.discounted(306, 100));
        helper.assertTrue(BookPrice.discounted(306, 0) == 306, "No discount at skill 0");
        helper.assertTrue(BookPrice.discounted(306, 50) == 192, "62.5 % of 306 rounded up: " + BookPrice.discounted(306, 50));
        helper.assertTrue(BookPrice.discounted(1, 100) == 1, "At least 1");
        helper.assertTrue(BookPrice.discounted(7, 100) == 2, "Rounded up: " + BookPrice.discounted(7, 100));
        helper.assertTrue(BookPrice.mean(306, 100) == 157, "Mean at skill 100: " + BookPrice.mean(306, 100));
        helper.assertTrue(BookPrice.mean(306, 0) == 306, "Mean at skill 0");
        helper.assertTrue(BookPrice.mean(1, 100) == 1, "Mean is at least 1");
        int successes = 0;
        int rolls = 4000;
        for (long seed = 0; seed < rolls; seed++) {
            int price = BookPrice.rolled(306, 100, seed);
            helper.assertTrue(price == 77 || price == 306, "A roll is a success or a failure, not " + price);
            helper.assertTrue(price == BookPrice.rolled(306, 100, seed), "The same seed rolls the same price");
            helper.assertTrue(BookPrice.rolled(306, 0, seed) == 306, "No skill never pays less");
            if (price == 77) {
                successes++;
            }
        }
        helper.assertTrue(Math.abs(successes - rolls * 65 / 100) < rolls / 25, "About 65 % succeed: " + successes + " of " + rolls);
        helper.succeed();
    }

    /**
     * In catch-up the Enchanter pays the mean price and does not roll: at skill 100 a level 30 offer (306 points) costs 157
     * points, which 8 nuggets cover (160), not the 4 of a success or the 16 of a failure.
     */
    private static void catchUpMeanPrice(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 30));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 30)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        StationTypeGameTests.setLevel(helper, new BlockPos(1, 1, 5), SettlementRules.MAX_LEVEL);
        Settler settler = enchanterAt(helper, setup, craft);
        settler.getSkills().set(enchanter(), new SettlerSkills.Skill(100, 0));
        helper.assertTrue(settler.getWork().effectiveLevel(new SettlerJob(enchanter(), craft)) == 100, "Works at skill 100");
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);

        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 1, "One book made (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()) == 30 - 8, "The mean price takes 8 nuggets: "
                + count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()));
        cleanUp(setup, settler);
        helper.succeed();
    }

    // ---------------------------------------------------------------- vanilla calculation

    /**
     * The rebuilt calculation: with 15 shelves around the table the topmost offer is always level 30, with none it is at most 8,
     * the same seed gives the same offers, and a book never gets Mending (a treasure enchantment).
     */
    private static void vanillaOffers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos table = helper.absolutePos(new BlockPos(4, 1, 4));
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.ENCHANTING_TABLE);
        VanillaOffers vanilla = new VanillaOffers();
        for (long seed = 0; seed < 60; seed++) {
            List<TableOffer> bare = vanilla.offers(level, table, seed);
            helper.assertTrue(bare.size() == 3 && bare.stream().allMatch(offer -> offer.level() <= 8), "Without shelves at most level 8: " + bare);
            helper.assertTrue(vanilla.offers(level, table, seed).equals(bare) || bare.stream().map(TableOffer::level).toList()
                    .equals(vanilla.offers(level, table, seed).stream().map(TableOffer::level).toList()), "The same seed gives the same levels");
        }
        for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS) {
            level.setBlockAndUpdate(table.offset(offset), Blocks.BOOKSHELF.defaultBlockState());
        }
        for (long seed = 0; seed < 200; seed++) {
            List<TableOffer> offers = vanilla.offers(level, table, seed);
            helper.assertTrue(offers.get(2).level() == 30, "15 shelves always offer level 30 on top: " + offers.get(2).level());
            Optional<TableOffer> topmost = TableOffers.topmost(level, table, seed);
            helper.assertTrue(topmost.isPresent() && topmost.get().level() == 30 && !topmost.get().enchantments().isEmpty(), "Topmost: " + topmost);
            for (TableOffer offer : offers) {
                helper.assertTrue(offer.enchantments().stream().noneMatch(instance -> instance.enchantment().is(Enchantments.MENDING)), "No Mending");
            }
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- making books

    /**
     * With a plain book and 3 nuggets in the Home Clerk store, a level 8 offer (57 points) turns them into one enchanted book
     * in the store: the book is used up, the nuggets that pay (no lapis), the enchantment of the offer is on the new book,
     * every plan draws its own seed and the book is made from the seed it was planned with.
     */
    private static void makesBook(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Long> seeds = new ArrayList<>();
        TableOffers.use(distinct(seeds, 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 2), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 6), new ItemStack(Items.LAPIS_LAZULI, 5)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = enchanterAt(helper, setup, craft);
        int exp = settler.getSkills().get(enchanter()).exp();
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);

        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 2, "Two enchanted books (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(count(level, setup.clerk(), Items.BOOK) == 0, "Both plain books used");
        helper.assertTrue(count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()) == 6 - 2 * LEVEL_EIGHT_NUGGETS, "Three nuggets pay each book");
        helper.assertTrue(count(level, setup.clerk(), Items.LAPIS_LAZULI) == 5, "No lapis is used");
        helper.assertTrue(count(level, setup.clerk(), stack -> stack.is(Items.ENCHANTED_BOOK) && rankTwo(stack)) == 2, "The offer's enchantment is on the books");
        helper.assertTrue(seeds.stream().distinct().count() >= 2, "Every book rolls its own seed: " + seeds);
        helper.assertTrue(seeds.size() >= 4, "Planned and made from the seed: " + seeds);
        helper.assertTrue(settler.getSkills().get(enchanter()).exp() > exp, "EXP gained");
        helper.assertTrue(settler.getWork().buffer(craft).isEmpty(), "Nothing left in the buffer: " + settler.getWork().buffer(craft).stacks());
        cleanUp(setup, settler);
        helper.succeed();
    }

    private static boolean rankTwo(ItemStack stack) {
        ItemEnchantments stored = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        return stored.size() == 1 && stored.keySet().stream().allMatch(holder -> stored.getLevel(holder) == 2);
    }

    /** An enchanted book that carries Sharpness II, so the store keeps it apart from a plain enchanted book. */
    private static ItemStack sharpBook(ServerLevel level) {
        ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
        EnchantmentHelper.updateEnchantments(book, enchantments -> enchantments.set(
                level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 2));
        return book;
    }

    /**
     * The Enchanter makes books until the Home Clerk store holds {@code book_cap} enchanted books, counting those that are
     * there already, and not one more.
     */
    private static void bookCap(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(distinct(new ArrayList<>(), 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 6), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 30), sharpBook(level)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = enchanterAt(helper, setup, craft);
        withCap(3, () -> CraftspersonGameTests.catchUp(level, settler, WORK_TICKS));
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 3, "One there and two made: " + count(level, setup.clerk(), Items.ENCHANTED_BOOK));
        helper.assertTrue(count(level, setup.clerk(), Items.BOOK) == 4, "Two plain books used: " + count(level, setup.clerk(), Items.BOOK));
        cleanUp(setup, settler);
        helper.succeed();
    }

    /** With the switch off the Enchanter makes no book; the switch is saved with the JobBlock's library; on again it makes one. */
    private static void switchOff(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = enchanterAt(helper, setup, craft);
        helper.assertTrue(BookSwitch.isOn(level, craft), "On by default");
        helper.assertTrue(BookSwitch.set(level, craft, false) && !BookSwitch.isOn(level, craft), "Switched off");
        helper.assertFalse(BookSwitch.set(level, craft, false), "Nothing changes when it is off already");
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 0, "No book while off");
        helper.assertTrue(count(level, setup.clerk(), Items.BOOK) == 1, "The plain book stays");

        SettlementBlock block = JobBlockSite.blockAt(level, craft).orElseThrow();
        helper.assertTrue(block.booksOff(enchanter()), "The switch lives in the Enchanter's library");
        helper.assertTrue(BookSwitch.set(level, craft, true), "Switched on");
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 1, "A book once it is on");
        cleanUp(setup, settler);
        helper.succeed();
    }

    // ---------------------------------------------------------------- missing things

    /** Without an XP item the Enchanter has nothing to pay with: "Missing inputs" and its thought bubble; nothing is posted for the XP item. */
    private static void missingXp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        Settler settler = enchanterAt(helper, setup, craft);
        settler.getWork().decideNow(level);

        helper.assertTrue(settler.getWork().status(craft) == JobStatus.MISSING_INPUTS, "Status: " + settler.getWork().status(craft));
        helper.assertTrue(settler.getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == ThoughtBubble.MISSING_INPUTS && show.on()),
                "The missing inputs bubble shows: " + settler.getWork().recentThoughts());
        helper.assertTrue(Requests.byPriority(setup.settlement()).isEmpty(), "No request for an XP item: " + Requests.byPriority(setup.settlement()));
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 0, "No book");
        cleanUp(setup, settler);
        helper.succeed();
    }

    /** Without an enchanting table in reach the Enchanter has no work place. */
    private static void noTable(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), false);
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        Settler settler = enchanterAt(helper, setup, craft);
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 0, "A crafting table does not make books");
        helper.assertTrue(settler.getWork().status(craft) == JobStatus.NO_WORK_PLACE, "Status: " + settler.getWork().status(craft));
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Without plain books the Enchanter posts a request for them at the Home Clerk; a Craftsperson with a pattern for the book makes
     * it (paper and leather are in the store); then the Enchanter makes the enchanted book.
     */
    private static void plainBookSubRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        Setup setup = setup(helper, List.of(new ItemStack(Items.PAPER, 3), new ItemStack(Items.LEATHER, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        BlockPos crafterBlock = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        Settler settler = enchanterAt(helper, setup, craft);
        Settler crafter = worker(helper, setup, crafterBlock, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
        CraftspersonGameTests.define(helper, crafterBlock, 0, Items.BOOK);

        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(Requests.byPriority(setup.settlement()).stream().anyMatch(request -> request.item().is(Items.BOOK) && request.amount() == 1),
                "A request for a plain book: " + Requests.byPriority(setup.settlement()));
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 0, "No book yet");

        CraftspersonGameTests.catchUp(level, crafter, WORK_TICKS);
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(count(level, setup.clerk(), Items.ENCHANTED_BOOK) == 1, "The enchanted book arrived (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()) == 0, "The nuggets paid for it");
        TestAssignments.unassign(setup.data(), crafterBlock);
        TestAssignments.unassign(setup.data(), craft);
        cleanUp(setup, settler);
        crafter.discard();
        helper.succeed();
    }

    // ---------------------------------------------------------------- window

    /**
     * The Books tab shows the switch and how many enchanted books the store holds against the cap; the founder switches it with the
     * menu button, a stranger's press is refused and changes nothing (spec #490).
     */
    private static void booksTab(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.ENCHANTED_BOOK), new ItemStack(Items.ENCHANTED_BOOK)));
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
        Settlement settlement = setup.settlement();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());

        BooksTabData data = BooksTabData.of(level, craft);
        helper.assertTrue(data.on() && data.books() == 2 && data.cap() == 20, "Data: " + data);
        JobBlockMenu strangerWindow = open(level, craft, stranger);
        JobBlockMenu founderWindow = open(level, craft, founder);
        BooksTab strangerTab = strangerWindow.tab(BooksTab.class).orElseThrow();
        BooksTab founderTab = founderWindow.tab(BooksTab.class).orElseThrow();
        helper.assertFalse(strangerWindow.clickMenuButton(stranger, strangerTab.switchButtonId(false)), "A stranger's press is not taken");
        helper.assertTrue(BookSwitch.isOn(level, craft), "A stranger switches nothing");
        helper.assertTrue(stranger.overlays().stream().filter(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY)).count() == 1, "One refusal: " + stranger.overlays());
        helper.assertTrue(founderWindow.clickMenuButton(founder, founderTab.switchButtonId(false)) && !BookSwitch.isOn(level, craft), "The founder switches it off");
        helper.assertFalse(BooksTabData.of(level, craft).on(), "The tab data follows");
        helper.assertTrue(founderWindow.clickMenuButton(founder, founderTab.switchButtonId(true)) && BookSwitch.isOn(level, craft), "And on again");
        TestAssignments.unassign(setup.data(), setup.clerk());
        helper.succeed();
    }

    // ---------------------------------------------------------------- add-on providers

    /** A table with a gold block under it is the add-on's own; its top offer is level 14 with Protection IV. */
    private static TableOfferProvider goldTables(List<BlockPos> asked) {
        return new TableOfferProvider() {
            @Override
            public boolean declares(ServerLevel level, BlockPos table) {
                return level.getBlockState(table.below()).is(Blocks.GOLD_BLOCK);
            }

            @Override
            public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
                asked.add(table);
                return List.of(new TableOffer(0, List.of()), new TableOffer(0, List.of()), new TableOffer(14, List.of(new EnchantmentInstance(
                        level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION), 4))));
            }
        };
    }

    private static boolean protectionFour(ItemStack stack) {
        ItemEnchantments stored = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        return stored.keySet().stream().anyMatch(holder -> holder.is(Enchantments.PROTECTION) && stored.getLevel(holder) == 4);
    }

    /**
     * A provider an add-on registers is used for the table it declares: the Enchanter's book carries the provider's enchantment and is
     * paid with the provider's level (14 offers 93 points, so 5 nuggets of 20), not with the default's level 8.
     */
    private static void addonOffers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> asked = new ArrayList<>();
        TableOfferProvider addon = goldTables(asked);
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        CivModApi.registerOfferProvider(addon);
        try {
            Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 6)));
            BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
            helper.setBlock(new BlockPos(3, 0, 5), Blocks.GOLD_BLOCK);
            Settler settler = enchanterAt(helper, setup, craft);
            CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
            helper.assertTrue(count(level, setup.clerk(), stack -> stack.is(Items.ENCHANTED_BOOK) && protectionFour(stack)) == 1,
                    "A book with the add-on's enchantment (status " + settler.getWork().status(craft) + ")");
            helper.assertTrue(count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()) == 1, "5 nuggets paid the add-on's level 14");
            helper.assertFalse(asked.isEmpty(), "The add-on's provider was asked");
            helper.assertTrue(asked.stream().allMatch(helper.absolutePos(new BlockPos(3, 1, 5))::equals), "Asked about the Enchanter's table: " + asked);
            cleanUp(setup, settler);
        } finally {
            TableOffers.unregister(addon);
        }
        helper.succeed();
    }

    /** A table the provider does not declare keeps the default offers, with the provider registered. */
    private static void addonOtherTable(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<BlockPos> asked = new ArrayList<>();
        TableOfferProvider addon = goldTables(asked);
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        CivModApi.registerOfferProvider(addon);
        try {
            Setup setup = setup(helper, List.of(new ItemStack(Items.BOOK, 1), new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 6)));
            BlockPos craft = workshop(helper, new BlockPos(1, 1, 5), true);
            Settler settler = enchanterAt(helper, setup, craft);
            CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
            helper.assertTrue(count(level, setup.clerk(), stack -> stack.is(Items.ENCHANTED_BOOK) && rankTwo(stack)) == 1,
                    "A book with the default's enchantment (status " + settler.getWork().status(craft) + ")");
            helper.assertTrue(count(level, setup.clerk(), ModItems.EXPERIENCE_NUGGET.get()) == 3, "3 nuggets paid the default's level 8");
            helper.assertTrue(asked.isEmpty(), "The add-on's provider made no offers: " + asked);
            cleanUp(setup, settler);
        } finally {
            TableOffers.unregister(addon);
        }
        helper.succeed();
    }

    /**
     * The registry behind the hook: the first registered provider that declares the table answers, one that does not declare it is
     * skipped, one that throws is skipped with the default taking over, and an unregistered one is asked no more.
     */
    private static void addonRegistry(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos table = helper.absolutePos(new BlockPos(4, 1, 4));
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.ENCHANTING_TABLE);
        TableOffers.use(fixed(new ArrayList<>(), 0, 0, 8));
        TableOfferProvider silent = new TableOfferProvider() {
            @Override
            public boolean declares(ServerLevel level, BlockPos table) {
                return false;
            }

            @Override
            public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
                throw new AssertionError("A provider that does not declare the table is never asked for offers");
            }
        };
        TableOfferProvider broken = new TableOfferProvider() {
            @Override
            public boolean declares(ServerLevel level, BlockPos table) {
                return true;
            }

            @Override
            public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
                throw new IllegalStateException("an add-on that fails");
            }
        };
        TableOfferProvider first = offersAt(level, 12);
        TableOfferProvider second = offersAt(level, 20);
        try {
            CivModApi.registerOfferProvider(silent);
            helper.assertTrue(TableOffers.topmost(level, table, 1L).map(TableOffer::level).orElse(-1) == 8, "A provider that does not declare the table changes nothing");
            CivModApi.registerOfferProvider(broken);
            helper.assertTrue(TableOffers.topmost(level, table, 1L).map(TableOffer::level).orElse(-1) == 8, "A failing provider falls back to the default");
            TableOffers.unregister(broken);
            CivModApi.registerOfferProvider(first);
            CivModApi.registerOfferProvider(second);
            CivModApi.registerOfferProvider(first);
            helper.assertTrue(TableOffers.topmost(level, table, 1L).map(TableOffer::level).orElse(-1) == 12, "The first provider that declares the table answers");
            TableOffers.unregister(first);
            helper.assertTrue(TableOffers.topmost(level, table, 1L).map(TableOffer::level).orElse(-1) == 20, "The next one answers once the first is gone (registered twice: once)");
            TableOffers.unregister(second);
            helper.assertTrue(TableOffers.topmost(level, table, 1L).map(TableOffer::level).orElse(-1) == 8, "The default answers when none is left");
        } finally {
            TableOffers.unregister(silent);
            TableOffers.unregister(broken);
            TableOffers.unregister(first);
            TableOffers.unregister(second);
            TableOffers.useVanilla();
        }
        helper.succeed();
    }

    /** A provider that declares every table and offers the given level on top. */
    private static TableOfferProvider offersAt(ServerLevel level, int offered) {
        return new TableOfferProvider() {
            @Override
            public boolean declares(ServerLevel level, BlockPos table) {
                return true;
            }

            @Override
            public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
                return List.of(offer(level, offered));
            }
        };
    }

    /** The window of the JobBlock at a position, as the server opens it for a player standing at the block. */
    private static JobBlockMenu open(ServerLevel level, BlockPos pos, net.minecraft.world.entity.player.Player player) {
        player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        SettlementBlock block = JobBlockSite.blockAt(level, pos).orElseThrow();
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), (JobBlockEntity) level.getBlockEntity(pos), JobBlockInfo.of(block.jobType(), block.level()));
        player.containerMenu = menu;
        return menu;
    }
}
