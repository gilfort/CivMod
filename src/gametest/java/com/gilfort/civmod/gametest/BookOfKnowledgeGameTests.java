package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.improvement.SettlerImprovements.Lesson;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.job.BookOffer;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Book of Knowledge (vault {@code Systems/Job Improvements.md}): the recipe, writing and reading at the
 * JobBlock and in catch-up, learning on the job, the skill minimum, the refusals, books that grow and saving.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class BookOfKnowledgeGameTests {

    private static final Identifier QUICK = Improvements.QUICK_WORK;
    private static final BlockPos BLOCK = new BlockPos(2, 1, 2);
    /** 2 in-game hours of decisions: the shipped writing and reading time. */
    private static final int DECISIONS = 20;

    private BookOfKnowledgeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "book_recipe", BookOfKnowledgeGameTests::recipe);
            TestFunctions.register(helper, "book_write", BookOfKnowledgeGameTests::write);
            TestFunctions.register(helper, "book_read", BookOfKnowledgeGameTests::read);
            TestFunctions.register(helper, "book_instant_once", BookOfKnowledgeGameTests::instantOnce);
            TestFunctions.register(helper, "book_waits", BookOfKnowledgeGameTests::waits);
            TestFunctions.register(helper, "book_refuses", BookOfKnowledgeGameTests::refuses);
            TestFunctions.register(helper, "book_grows", BookOfKnowledgeGameTests::grows);
            TestFunctions.register(helper, "book_saved", BookOfKnowledgeGameTests::saved);
            TestFunctions.register(helper, "book_addon", BookOfKnowledgeGameTests::addonImprovement);
            TestFunctions.register(helper, "book_catch_up", BookOfKnowledgeGameTests::catchUp);
        });
    }

    // ---------------------------------------------------------------- fixtures

    private static Settlement settlement(GameTestHelper helper) {
        BlockPos block = helper.absolutePos(BLOCK);
        TestSettlements.place(helper, block, ModJobs.LUMBERJACK.get(), 1);
        return SettlementData.get(helper.getLevel()).settlementAt(block).orElseThrow();
    }

    /** A Lumberjack next to its JobBlock. */
    private static Settler lumberjack(GameTestHelper helper, Settlement settlement, BlockPos at) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(at));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        settler.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), helper.absolutePos(BLOCK)));
        return settler;
    }

    private static Settler lumberjack(GameTestHelper helper, Settlement settlement) {
        return lumberjack(helper, settlement, new BlockPos(2, 1, 3));
    }

    private static Job lumberjackJob() {
        return ModJobs.LUMBERJACK.get();
    }

    private static Job minerJob() {
        return ModJobs.MINER.get();
    }

    private static ItemStack emptyBook() {
        return new ItemStack(ModItems.BOOK_OF_KNOWLEDGE.get());
    }

    private static ItemStack writtenBook(Job job, int tier) {
        ItemStack book = emptyBook();
        BookOfKnowledgeItem.write(book, new Knowledge(Map.of(job, Map.of(QUICK, tier))));
        return book;
    }

    private static Optional<ItemStack> carriedBook(Settler settler) {
        return settler.getInventory().getItems().stream().filter(stack -> stack.is(ModItems.BOOK_OF_KNOWLEDGE.get())).findFirst();
    }

    private static void decide(Settler settler, int times) {
        for (int i = 0; i < times; i++) {
            settler.getWork().decideNow((ServerLevel) settler.level());
        }
    }

    /** Lets the settler take the book and work on it until it is done: one decision to start and the working time. */
    private static void study(GameTestHelper helper, Settler settler, ItemStack book) {
        helper.assertValueEqual(settler.getWork().offerBook(book), BookOffer.TAKEN, "Taken");
        decide(settler, DECISIONS + 1);
        helper.assertTrue(settler.getWork().bookTask().isEmpty(), "Done");
    }

    private static int tier(Settler settler, Job job) {
        return settler.getImprovements().tier(job, QUICK);
    }

    private static Optional<Lesson> lesson(Settler settler, Job job) {
        return settler.getImprovements().lesson(job, QUICK);
    }

    private static void skill(Settler settler, int level) {
        settler.getSkills().set(lumberjackJob(), new SettlerSkills.Skill(level, 0));
    }

    private static void gain(Settler settler, int amount) {
        Talent.gainExp(settler, lumberjackJob(), amount, 100);
    }

    // ---------------------------------------------------------------- tests

    private static void recipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CraftingInput input = CraftingInput.of(2, 1, List.of(new ItemStack(Items.WRITABLE_BOOK), new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get())));
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is(ModItems.BOOK_OF_KNOWLEDGE.get()), "Crafts the book");
        helper.succeed();
    }

    /** A click hands the empty book over; two hours at the JobBlock write it, and it stays in the pockets with a bubble. */
    private static void write(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper));
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(2, 0, 0));
        settler.getImprovements().set(minerJob(), QUICK, new Progress(1, 0, 0));
        OwnershipPlayer player = OwnershipPlayer.of(helper, "player");
        player.setItemInHand(InteractionHand.MAIN_HAND, emptyBook());
        player.interactOn(settler, InteractionHand.MAIN_HAND, settler.position());
        helper.assertTrue(player.getMainHandItem().isEmpty() && carriedBook(settler).isPresent(), "The settler has the book");
        decide(settler, DECISIONS);
        helper.assertTrue(BookOfKnowledgeItem.knowledge(carriedBook(settler).orElseThrow()).isEmpty(), "Not written before two hours");
        helper.assertValueEqual(settler.getWork().status(settler.getJobs().get(0).jobBlock()), JobStatus.WRITING_BOOK, "Status");
        decide(settler, 1);
        Knowledge written = BookOfKnowledgeItem.knowledge(carriedBook(settler).orElseThrow());
        helper.assertValueEqual(written, new Knowledge(Map.of(lumberjackJob(), Map.of(QUICK, 2), minerJob(), Map.of(QUICK, 1))), "All Jobs");
        helper.assertTrue(settler.getWork().recentThoughts().stream()
                .anyMatch(show -> show.bubble() == ThoughtBubble.KNOWLEDGE_BOOK && show.on()), "A bubble reports the book");
        settler.discard();
        helper.succeed();
    }

    /** One tier at once, the next ones with the EXP of the work, each at full cost and with its skill. */
    private static void read(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper));
        study(helper, settler, writtenBook(lumberjackJob(), 3));
        helper.assertValueEqual(tier(settler, lumberjackJob()), 1, "Tier I at once");
        helper.assertValueEqual(lesson(settler, lumberjackJob()), Optional.of(new Lesson(3, false)), "The rest is learned on the job");
        helper.assertValueEqual(SettlerInfo.of(settler).jobStates().get(0).research().stream()
                .filter(info -> info.id().equals(QUICK)).findFirst().orElseThrow().taught(), 3, "The window shows it");
        helper.assertTrue(carriedBook(settler).isPresent(), "The book stays");
        skill(settler, 20);
        gain(settler, 499);
        helper.assertTrue(tier(settler, lumberjackJob()) == 1 && settler.getSkills().get(lumberjackJob()).level() > 20,
                "Skill EXP as usual, tier II costs 500");
        gain(settler, 1);
        helper.assertValueEqual(tier(settler, lumberjackJob()), 2, "Tier II");
        skill(settler, 39);
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(2, 0, 0));
        Talent.gainExp(settler, lumberjackJob(), 10, 20);
        helper.assertValueEqual(settler.getImprovements().progress(lumberjackJob(), QUICK).exp(), 0, "Tier III waits for skill 40");
        skill(settler, 40);
        gain(settler, 1000);
        helper.assertTrue(tier(settler, lumberjackJob()) == 3 && lesson(settler, lumberjackJob()).isEmpty(), "Learned everything");
        // Research on the same improvement takes the EXP once.
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(0, 0, 0));
        study(helper, settler, writtenBook(lumberjackJob(), 3));
        helper.assertTrue(settler.getImprovements().choose(lumberjackJob(), Optional.of(QUICK)), "Researched");
        gain(settler, 100);
        helper.assertValueEqual(settler.getImprovements().progress(lumberjackJob(), QUICK).exp(), 100, "Not twice");
        settler.discard();
        helper.succeed();
    }

    /** One tier at once per improvement, however many books; EXP already paid stays. */
    private static void instantOnce(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper));
        helper.assertTrue(settler.getImprovements().choose(lumberjackJob(), Optional.of(QUICK)), "Researched");
        gain(settler, 150);
        study(helper, settler, writtenBook(lumberjackJob(), 1));
        helper.assertValueEqual(settler.getImprovements().progress(lumberjackJob(), QUICK), new Progress(1, 150, 0), "The EXP stays");
        skill(settler, 40);
        study(helper, settler, writtenBook(lumberjackJob(), 2));
        study(helper, settler, writtenBook(lumberjackJob(), 3));
        helper.assertValueEqual(tier(settler, lumberjackJob()), 1, "No second tier at once");
        helper.assertValueEqual(lesson(settler, lumberjackJob()), Optional.of(new Lesson(3, false)), "Learned on the job");
        settler.discard();
        helper.succeed();
    }

    /** Knowledge waits for the skill, the first tier included, and for a Job until the settler takes it. */
    private static void waits(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper));
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(1, 0, 0));
        ItemStack book = writtenBook(lumberjackJob(), 3);
        BookOfKnowledgeItem.write(book, BookOfKnowledgeItem.knowledge(book).with(minerJob(), QUICK, 2));
        study(helper, settler, book);
        helper.assertTrue(tier(settler, lumberjackJob()) == 1 && tier(settler, minerJob()) == 0, "Both wait");
        skill(settler, 20);
        gain(settler, 1);
        helper.assertValueEqual(tier(settler, lumberjackJob()), 2, "The skill lets the tier in at once");
        helper.assertValueEqual(tier(settler, minerJob()), 0, "No Miner yet");
        settler.addJob(new SettlerJob(minerJob(), helper.absolutePos(new BlockPos(5, 1, 5))));
        helper.assertTrue(tier(settler, minerJob()) == 1 && lesson(settler, minerJob()).equals(Optional.of(new Lesson(2, false))),
                "Its tier comes with the Job");
        settler.discard();
        helper.succeed();
    }

    private static void refuses(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper);
        Settler settler = lumberjack(helper, settlement);
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.NOTHING_TO_WRITE, "Nothing to write");
        settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(2, 0, 0));
        helper.assertValueEqual(settler.getWork().offerBook(writtenBook(lumberjackJob(), 2)), BookOffer.NOTHING_NEW, "Nothing new");
        for (int i = 0; i < Settler.POCKETS_SIZE; i++) {
            settler.getInventory().setItem(Settler.POCKETS_START + i, new ItemStack(Items.STICK));
        }
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.NO_FREE_SLOT, "Full pockets");
        settler.getInventory().setItem(Settler.POCKETS_START, ItemStack.EMPTY);
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.TAKEN, "Taken");
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.BUSY, "One at a time");
        decide(settler, 5);
        ItemStack taken = settler.getInventory().removeItemNoUpdate(Settler.POCKETS_START);
        decide(settler, DECISIONS);
        helper.assertTrue(settler.getWork().bookTask().isEmpty() && BookOfKnowledgeItem.knowledge(taken).isEmpty(), "Taking it out stops");

        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());
        stranger.setItemInHand(InteractionHand.MAIN_HAND, emptyBook());
        stranger.interactOn(settler, InteractionHand.MAIN_HAND, settler.position());
        helper.assertTrue(!stranger.getMainHandItem().isEmpty() && settler.getWork().bookTask().isEmpty(), "A stranger may not");

        settler.removeJob(helper.absolutePos(BLOCK));
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.NO_JOB, "No Job");
        settler.discard();
        helper.succeed();
    }

    /** A new tier goes into every written book in the pockets, the higher tier staying. */
    private static void grows(GameTestHelper helper) {
        Settler settler = lumberjack(helper, settlement(helper));
        ItemStack book = writtenBook(minerJob(), 3);
        settler.getInventory().setItem(Settler.POCKETS_START, book);
        settler.getInventory().setItem(Settler.POCKETS_START + 1, emptyBook());
        settler.getImprovements().choose(lumberjackJob(), Optional.of(QUICK));
        gain(settler, 200);
        settler.getImprovements().set(minerJob(), QUICK, new Progress(1, 0, 0));
        helper.assertValueEqual(BookOfKnowledgeItem.knowledge(settler.getInventory().getItem(Settler.POCKETS_START)),
                new Knowledge(Map.of(minerJob(), Map.of(QUICK, 3), lumberjackJob(), Map.of(QUICK, 1))), "Added, the higher tier stays");
        helper.assertTrue(BookOfKnowledgeItem.knowledge(settler.getInventory().getItem(Settler.POCKETS_START + 1)).isEmpty(), "Empty stays empty");
        settler.discard();
        helper.succeed();
    }

    /** Lessons and a half written book survive saving, which death and revival use too. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = lumberjack(helper, settlement(helper));
        study(helper, settler, writtenBook(lumberjackJob(), 3));
        helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.TAKEN, "Writing");
        decide(settler, 5);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        settler.discard();
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        helper.assertValueEqual(lesson(loaded, lumberjackJob()), Optional.of(new Lesson(3, false)), "Lesson");
        helper.assertValueEqual(loaded.getWork().bookTask(), settler.getWork().bookTask(), "Task");
        helper.assertTrue(loaded.getWork().bookTask().orElseThrow().ticks() > 0, "With its time");
        helper.succeed();
    }

    /** An improvement an add-on registered goes through a book like CivMod's own. */
    private static void addonImprovement(GameTestHelper helper) {
        Identifier ringing = Identifier.fromNamespaceAndPath("civmod_example", "long_ringing");
        Job ringer = ModJobs.REGISTRY.getValue(Identifier.fromNamespaceAndPath("civmod_example", "bell_ringer"));
        Settlement settlement = settlement(helper);
        Settler writer = lumberjack(helper, settlement);
        writer.getImprovements().set(ringer, ringing, new Progress(2, 0, 0));
        study(helper, writer, emptyBook());
        Settler reader = lumberjack(helper, settlement, new BlockPos(3, 1, 2));
        study(helper, reader, carriedBook(writer).orElseThrow());
        reader.addJob(new SettlerJob(ringer, helper.absolutePos(new BlockPos(5, 1, 5))));
        helper.assertValueEqual(reader.getImprovements().tier(ringer, ringing), 1, "Tier I at once");
        helper.assertValueEqual(reader.getImprovements().lesson(ringer, ringing), Optional.of(new Lesson(2, false)), "Tier II on the job");
        writer.discard();
        reader.discard();
        helper.succeed();
    }

    /** A missed day writes the book. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || settler.getWork().scan(settler.getJobs().get(0).jobBlock()).map(ScanResult::isEmpty).orElse(true)) {
                return;
            }
            done[0] = true;
            settler.getImprovements().set(lumberjackJob(), QUICK, new Progress(1, 0, 0));
            helper.assertValueEqual(settler.getWork().offerBook(emptyBook()), BookOffer.TAKEN, "Writing");
            long clock = level.getOverworldClockTime();
            settler.getWork().setCatchUp(clock - 24000L, clock);
            CatchUp.runNow(level, List.of(settler));
            helper.assertFalse(BookOfKnowledgeItem.knowledge(carriedBook(settler).orElseThrow()).isEmpty(), "Written while away");
            settler.discard();
            helper.succeed();
        });
    }
}
