package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.api.ProducingProfile;
import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.job.CraftspersonProfile;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.TestAssignments;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the own work step of a Producing Job (#509, vault {@code Systems/Producing Jobs.md}): a test Specialization
 * of the Craftsperson, the Whittler, unlocked by a lodestone. Its step claims requests for bowls (and wins over the bowl
 * pattern of its library), makes each from two planks at the crafting table, hands a stick back and makes paper from sugar
 * cane when nothing is requested. Everything around the step is the shared loop's: the tests check it through the real
 * server paths, live and in catch-up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class OwnStepGameTests {

    private static final Identifier WHITTLER = CivMod.id("gametest_whittler");
    /** Plenty of work time of the previous workday for a few executions at job factor 0.3. */
    private static final long WORK_TICKS = 6000L;
    private static final int PAPER_STOCK = 3;
    private static final int PLANKS_PER_BOWL = 2;
    private static final int XP_PER_EXECUTION = 2;

    private OwnStepGameTests() {
    }

    /** The Whittler's step. */
    private static final class Whittling implements OwnStep {

        @Override
        public boolean claims(ServerLevel level, Request request) {
            return request.item().is(Items.BOWL);
        }

        @Override
        public Plan plan(Context context, Request request, Map<ItemKey, Integer> have) {
            return new Plan(stack -> stack.is(Items.BOWL), List.of(ItemKey.of(Items.OAK_PLANKS), ItemKey.of(Items.OAK_PLANKS)), request.amount(), 2.0);
        }

        @Override
        public Optional<Plan> idle(Context context, Map<ItemKey, Integer> have) {
            int paper = have.getOrDefault(ItemKey.of(Items.PAPER), 0);
            return paper >= PAPER_STOCK ? Optional.empty()
                    : Optional.of(Plan.of(stack -> stack.is(Items.PAPER), List.of(ItemKey.of(Items.SUGAR_CANE)), PAPER_STOCK - paper));
        }

        @Override
        public List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed) {
            if (consumed.getFirst().is(Items.SUGAR_CANE)) {
                return List.of(new ItemStack(Items.PAPER));
            }
            ItemStack bowl = new ItemStack(Items.BOWL);
            bowl.set(DataComponents.CUSTOM_NAME, Component.literal("Whittled"));
            return List.of(bowl, new ItemStack(Items.STICK));
        }

        @Override
        public XpGain xp(Context context, List<ItemStack> produced) {
            return XpGain.of(XP_PER_EXECUTION);
        }
    }

    /** The Whittler's profile: crafting at crafting tables, plus the own step. */
    private static final class WhittlerProfile implements ProducingProfile {

        private final Optional<OwnStep> step = Optional.of(new Whittling());

        @Override
        public List<RecipeType<?>> recipeTypes() {
            return List.of(RecipeType.CRAFTING);
        }

        @Override
        public net.minecraft.tags.TagKey<Block> station(RecipeType<?> type) {
            return CraftspersonProfile.STATION;
        }

        @Override
        public Optional<OwnStep> ownStep() {
            return step;
        }
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(CivModApi.JOB_REGISTRY, helper -> helper.register(WHITTLER, Job.builder(JobCategory.PRODUCING).parent(ModJobs.CRAFTSPERSON)
                .icon(() -> Items.BOWL).unlockItem(() -> Items.LODESTONE).baseExp(2).jobFactor(0.3).profile(WhittlerProfile::new).build()));
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "own_step_serves_claimed_request", OwnStepGameTests::servesClaimedRequest);
            register(helper, "own_step_missing_inputs", OwnStepGameTests::missingInputs);
            register(helper, "own_step_idle_work", OwnStepGameTests::idleWork);
            register(helper, "own_step_sub_request", OwnStepGameTests::subRequest);
            register(helper, "own_step_live_round", OwnStepGameTests::liveRound);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static Job whittler() {
        return StationTypeGameTests.job(WHITTLER);
    }

    /** A level-2 Craftsperson JobBlock with the Whittler unlocked by a lodestone in its second Station Types slot. */
    private static BlockPos workshop(GameTestHelper helper, BlockPos relative) {
        BlockPos pos = CraftspersonGameTests.craftsperson(helper, relative);
        StationTypeGameTests.setLevel(helper, relative, 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, pos, 1, Items.LODESTONE), "A lodestone unlocks the Whittler");
        return pos;
    }

    private record Setup(BlockPos clerk, SettlementData data, Settlement settlement) {
    }

    /** A working Clerk whose storage holds the items; a Min rule for the wanted item if there is one. */
    private static Setup setup(GameTestHelper helper, List<ItemStack> stock, Optional<Item> wanted, int amount) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(new BlockPos(4, 1, 1)));
        for (int i = 0; i < stock.size(); i++) {
            chest.setItem(i, stock.get(i).copy());
        }
        wanted.ifPresent(item -> helper.assertTrue(StockRules.setRule(data, clerk, StockRule.minimum(0, ItemKey.of(item), amount, 0)), "Rule set"));
        StockRules.check(level, clerk, ClerkGameTests.MORNING);
        return new Setup(clerk, data, settlement);
    }

    /** A settler working the Whittler at the JobBlock. */
    private static Settler worker(GameTestHelper helper, Setup setup, BlockPos craft) {
        return worker(helper, setup, craft, new BlockPos(2, 1, 7), "Wilma", whittler());
    }

    private static Settler worker(GameTestHelper helper, Setup setup, BlockPos jobBlock, BlockPos at, String name, Job job) {
        Settler settler = ClerkGameTests.settler(helper, at, setup.data(), setup.settlement());
        settler.setCustomName(Component.literal(name));
        settler.getFood().setMorningDay(Math.floorDiv(helper.getLevel().getOverworldClockTime(), 24000L));
        helper.assertTrue(TestAssignments.assign(setup.data(), jobBlock, settler.getUUID(), name, setup.settlement().id(), List.of(), job)
                == JobAssignments.AssignResult.OK, name + " assigned");
        settler.addJob(new SettlerJob(job, jobBlock));
        return settler;
    }

    private static int count(ServerLevel level, BlockPos clerk, Predicate<ItemStack> kind) {
        return com.gilfort.civmod.logistics.ClerkStorage.stock(level, clerk, true).count(kind);
    }

    private static int count(ServerLevel level, BlockPos clerk, Item item) {
        return count(level, clerk, stack -> stack.is(item));
    }

    private static void cleanUp(Setup setup, Settler settler) {
        TestAssignments.unassign(setup.data(), setup.clerk());
        settler.discard();
    }

    /**
     * The step claims the request for 2 bowls and wins over the bowl pattern of the Whittler's library: the bowls are the
     * step's (named), made from 2 planks each, the stick it hands back is delivered with them, the request is done, and
     * the shared EXP and XP are paid per execution.
     */
    private static void servesClaimedRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.OAK_PLANKS, 4)), Optional.of(Items.BOWL), 2);
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        helper.assertTrue(Patterns.setOutput(level, craft, whittler(), 0, ItemKey.of(Items.BOWL)).orElseThrow().checked(), "A bowl pattern is checked");
        Settler settler = worker(helper, setup, craft);
        int exp = settler.getSkills().get(whittler()).exp();
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);

        helper.assertTrue(count(level, setup.clerk(), stack -> stack.is(Items.BOWL) && stack.has(DataComponents.CUSTOM_NAME)) == 2,
                "Two bowls of the step, not of the pattern (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(count(level, setup.clerk(), Items.OAK_PLANKS) == 0, "4 planks used up, 2 per bowl");
        helper.assertTrue(count(level, setup.clerk(), Items.STICK) == 2, "The sticks handed back are delivered with the bowls");
        helper.assertTrue(Requests.byPriority(setup.settlement()).isEmpty(), "Request done: " + Requests.byPriority(setup.settlement()));
        helper.assertTrue(settler.getXp().points() == 2 * XP_PER_EXECUTION, "XP per execution: " + settler.getXp().points());
        helper.assertTrue(settler.getSkills().get(whittler()).exp() > exp, "EXP gained");
        helper.assertTrue(settler.getWork().buffer(craft).isEmpty(), "Nothing left in the buffer: " + settler.getWork().buffer(craft).stacks());
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * With one plank in stock the request stays open and shows what is missing; the status is "Missing inputs", which
     * shows as the thought bubble of the shared loop.
     */
    private static void missingInputs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.OAK_PLANKS, 1)), Optional.of(Items.BOWL), 1);
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        Settler settler = worker(helper, setup, craft);
        settler.getWork().decideNow(level);

        Request request = Requests.byPriority(setup.settlement()).getFirst();
        helper.assertTrue(request.missing().equals(List.of(new Request.Missing(ItemKey.of(Items.OAK_PLANKS), 1))),
                "Missing: 1× planks: " + request.missing());
        helper.assertTrue(settler.getWork().status(craft) == JobStatus.MISSING_INPUTS, "Status: " + settler.getWork().status(craft));
        helper.assertTrue(settler.getWork().recentThoughts()
                            .contains(new ThoughtBubble.Show(settler.getId(), ThoughtBubble.MISSING_INPUTS, Items.OAK_PLANKS, true)),
                "The missing inputs bubble shows the planks: " + settler.getWork().recentThoughts());
        helper.assertTrue(count(level, setup.clerk(), Items.BOWL) == 0, "No bowl");
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * Without a request the step works on its own, like "Always produce": it makes paper from the sugar cane in stock up
     * to the stock it wants and delivers it to the Home Clerk, and the idle work is no error status afterwards.
     */
    private static void idleWork(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.SUGAR_CANE, 5)), Optional.empty(), 0);
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        Settler settler = worker(helper, setup, craft);
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);

        helper.assertTrue(count(level, setup.clerk(), Items.PAPER) == PAPER_STOCK, "Paper up to the wanted stock: " + count(level, setup.clerk(), Items.PAPER));
        helper.assertTrue(count(level, setup.clerk(), Items.SUGAR_CANE) == 5 - PAPER_STOCK, "Sugar cane used: " + count(level, setup.clerk(), Items.SUGAR_CANE));
        helper.assertTrue(settler.getXp().points() == PAPER_STOCK * XP_PER_EXECUTION, "XP per execution: " + settler.getXp().points());
        cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * The shared loop asks the settlement for what the step lacks, as for a pattern: with a log in stock and no planks the
     * Whittler posts a child request for planks, a Craftsperson makes them, they wait held at the Clerk for the bowl
     * request, and the Whittler makes the bowl.
     */
    private static void subRequest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = setup(helper, List.of(new ItemStack(Items.OAK_LOG, 1)), Optional.of(Items.BOWL), 1);
        UUID bowl = Requests.claimable(setup.settlement()).getFirst().id();
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        BlockPos planker = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        Settler whittler = worker(helper, setup, craft);
        Settler crafter = worker(helper, setup, planker, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
        CraftspersonGameTests.define(helper, planker, 0, Items.OAK_PLANKS);

        CraftspersonGameTests.catchUp(level, whittler, WORK_TICKS);
        List<Request> children = Requests.children(setup.settlement(), bowl);
        helper.assertTrue(children.size() == 1 && children.getFirst().item().is(Items.OAK_PLANKS) && children.getFirst().amount() == PLANKS_PER_BOWL,
                "A child request for the planks the step lacks: " + children);
        helper.assertTrue(count(level, setup.clerk(), Items.BOWL) == 0, "No bowl yet");

        CraftspersonGameTests.catchUp(level, crafter, WORK_TICKS);
        CraftspersonGameTests.catchUp(level, whittler, WORK_TICKS);
        helper.assertTrue(count(level, setup.clerk(), Items.BOWL) == 1, "The bowl arrived (status " + whittler.getWork().status(craft) + ")");
        helper.assertTrue(Requests.byPriority(setup.settlement()).isEmpty(), "Everything done: " + Requests.byPriority(setup.settlement()));
        TestAssignments.unassign(setup.data(), planker);
        TestAssignments.unassign(setup.data(), craft);
        cleanUp(setup, whittler);
        crafter.discard();
        helper.succeed();
    }

    /**
     * Live play: the Whittler walks to its planks in the collect inventory, works the step at the crafting table over the
     * shared work time and walks the bowl to the posting Clerk.
     */
    private static void liveRound(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                for (int y = 1; y < 4; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        BlockPos craft = workshop(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(4, 1, 6));
        ((Container) level.getBlockEntity(craft)).setItem(0, new ItemStack(Items.OAK_PLANKS, PLANKS_PER_BOWL));
        Request request = Requests.post(data, settlement, ItemKey.of(Items.BOWL), 1, Optional.of(clerk), Optional.empty());
        Setup setup = new Setup(clerk, data, settlement);
        Settler settler = worker(helper, setup, craft);
        settler.getSkills().set(whittler(), new com.gilfort.civmod.job.SettlerSkills.Skill(100, 0));
        settler.setNoAi(false);
        Container clerkSlots = ClerkGameTests.store(level, clerk);
        helper.succeedWhen(() -> {
            helper.assertTrue(clerkSlots.countItem(Items.BOWL) == 1, "The bowl is delivered to the Clerk; status " + settler.getWork().status(craft)
                    + ", buffer " + settler.getWork().buffer(craft).stacks() + ", request " + Requests.get(settlement, request.id())
                    + ", at " + helper.relativePos(settler.blockPosition()));
            helper.assertTrue(Requests.get(settlement, request.id()).isEmpty(), "Request done");
            helper.assertTrue(settler.getXp().points() == XP_PER_EXECUTION, "XP: " + settler.getXp().points());
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }
}
