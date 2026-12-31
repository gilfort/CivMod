package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.Tavern;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.Schedule;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.SettlerJobs;
import com.gilfort.civmod.origin.Rescuer;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments.AssignResult;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.TimeWindow;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the time window of a job (#549, vault {@code Systems/Jobs.md}). The clock of the test environment stands at
 * 08:00 (day time 2000), so a window is closed or open by its hours alone.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class TimeWindowGameTests {

    private static final Optional<TimeWindow> CLOSED_NOW = Optional.of(new TimeWindow(15, 20));
    private static final Optional<TimeWindow> OPEN_NOW = Optional.of(new TimeWindow(6, 12));
    private static final long EIGHT = 2000L;
    private static final long HALF_PAST_THREE = 9500L;
    private static final long SEVEN_PM = 13000L;

    private TimeWindowGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "time_window_skip", TimeWindowGameTests::skip);
            register(helper, "time_window_laborer", TimeWindowGameTests::laborer);
            register(helper, "time_window_delivers", TimeWindowGameTests::delivers);
            register(helper, "time_window_counter", TimeWindowGameTests::counter);
            register(helper, "time_window_pantry", TimeWindowGameTests::pantry);
            register(helper, "time_window_evening", TimeWindowGameTests::evening);
            register(helper, "time_window_saved", TimeWindowGameTests::saved);
            register(helper, "time_window_refused", TimeWindowGameTests::refused);
            register(helper, "time_window_catch_up", TimeWindowGameTests::catchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A Lumberjack (the helper's) that is the Clerk of a second JobBlock, in that priority. */
    private static Settler lumberjackAndClerk(GameTestHelper helper, List<long[]> forced) {
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(7, 1, 7), ModBlocks.CLERK_BLOCK.get());
        BlockPos clerk = helper.absolutePos(new BlockPos(7, 1, 7));
        helper.assertTrue(SettlementWorld.assign(level, clerk, settler, ModJobs.CLERK.get()) == AssignResult.OK, "Also the Clerk");
        return settler;
    }

    private static boolean works(Settler settler, SettlerJob job) {
        return settler.getWork().activeJob().filter(active -> active.jobBlock().equals(job.jobBlock())).isPresent();
    }

    private static JobStatus shown(Settler settler, int index) {
        return SettlerInfo.of(settler).jobStates().get(index).status();
    }

    private static void setWindow(GameTestHelper helper, Settler settler, int index, Optional<TimeWindow> window) {
        helper.assertTrue(SettlementWorld.setJobWindow(helper.getLevel(), settler, settler.getJobs().get(index).jobBlock(), window),
                "Window set: " + window);
    }

    private static void cleanUp(GameTestHelper helper, List<long[]> forced, Settler... settlers) {
        for (Settler settler : settlers) {
            SettlementWorld.unassignAll(helper.getLevel(), settler);
            settler.discard();
        }
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        helper.succeed();
    }

    /** Outside its window a job is skipped and marked; the next job of the list works. Without a window it applies again. */
    private static void skip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = lumberjackAndClerk(helper, forced);
        SettlerJob lumber = settler.getJobs().get(0);
        SettlerJob clerk = settler.getJobs().get(1);
        setWindow(helper, settler, 0, CLOSED_NOW);
        helper.assertTrue(shown(settler, 0) == JobStatus.OUTSIDE_HOURS, "Marked at once: " + shown(settler, 0));
        settler.getWork().decideNow(level);
        helper.assertTrue(works(settler, clerk), "The next job works: " + settler.getWork().activeJob());
        helper.assertTrue(shown(settler, 0) == JobStatus.OUTSIDE_HOURS, "Still marked: " + shown(settler, 0));

        setWindow(helper, settler, 0, Optional.empty());
        helper.assertFalse(shown(settler, 0) == JobStatus.OUTSIDE_HOURS, "No window, no mark");
        helper.succeedWhen(() -> {
            settler.getWork().decideNow(level);
            helper.assertTrue(works(settler, lumber), "Lumberjack again: " + settler.getWork().activeJob());
            cleanUp(helper, forced, settler);
        });
    }

    /** With every job outside its window the settler is a Laborer. */
    private static void laborer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        // The Laborer helps at a block the settler holds no Job at.
        TestSettlements.setBlock(helper, new BlockPos(7, 1, 7), ModBlocks.LUMBERJACK_BLOCK.get());
        setWindow(helper, settler, 0, CLOSED_NOW);
        helper.succeedWhen(() -> {
            settler.getWork().decideNow(level);
            helper.assertTrue(settler.getWork().helping().isPresent(), "Helps as a Laborer: " + settler.getWork().status(settler.getJobs().get(0).jobBlock()));
            cleanUp(helper, forced, settler);
        });
    }

    /** A window that closes during work: the buffer is delivered, then the settler switches. */
    private static void delivers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = lumberjackAndClerk(helper, forced);
        SettlerJob lumber = settler.getJobs().get(0);
        SettlerJob clerk = settler.getJobs().get(1);
        settler.getWork().decideNow(level);
        settler.getWork().buffer(lumber.jobBlock()).add(new ItemStack(Items.OAK_LOG, 5));
        setWindow(helper, settler, 0, CLOSED_NOW);
        settler.getWork().decideNow(level);
        helper.assertTrue(shown(settler, 0) == JobStatus.DELIVERING, "Delivers first: " + shown(settler, 0));
        Container dropOff = (Container) level.getBlockEntity(lumber.jobBlock());
        helper.succeedWhen(() -> {
            helper.assertTrue(settler.getWork().buffer(lumber.jobBlock()).count() == 0, "Buffer not yet delivered");
            helper.assertTrue(dropOff.countItem(Items.OAK_LOG) >= 5, "Logs in the drop-off");
            settler.getWork().decideNow(level);
            helper.assertTrue(works(settler, clerk), "Then the next job: " + settler.getWork().activeJob());
            helper.assertTrue(shown(settler, 0) == JobStatus.OUTSIDE_HOURS, "Marked: " + shown(settler, 0));
            cleanUp(helper, forced, settler);
        });
    }

    /** A Clerk's counter is open inside the window only; a window never opens it after the shift. */
    private static void counter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, clerk, clara, ModJobs.CLERK.get()) == AssignResult.OK, "Clerk");
        long day = DayClock.day(level);
        helper.assertTrue(ClerkStorage.working(level, clerk, EIGHT), "Open without a window");

        setWindow(helper, clara, 0, CLOSED_NOW);
        helper.assertFalse(ClerkStorage.working(level, clerk, EIGHT), "Closed in the morning");
        helper.assertTrue(ClerkStorage.working(level, clerk, HALF_PAST_THREE), "Open inside the window");
        helper.assertFalse(ClerkStorage.working(level, clerk, SEVEN_PM), "The shift still ends at 18:00");
        SettlementBlock block = StationTypeGameTests.block(level, clerk);
        helper.assertFalse(ClerkStorage.working(block, day, EIGHT), "The block alone knows the window");
        cleanUp(helper, List.of(), clara);
    }

    /** A Pantry whose Host has a window gives no food outside it; a Pantry without a Host still does. */
    private static void pantry(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.PANTRY_BLOCK.get());
        BlockPos pantry = helper.absolutePos(new BlockPos(1, 1, 1));
        ((Container) level.getBlockEntity(pantry)).setItem(0, new ItemStack(Items.BREAD, 8));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(pantry).orElseThrow();
        Settler host = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, pantry, host, ModJobs.TAVERN_HOST.get()) == AssignResult.OK, "Tavern Host");
        setWindow(helper, host, 0, CLOSED_NOW);
        BlockPos from = helper.absolutePos(new BlockPos(3, 1, 3));
        helper.assertTrue(nearestFood(level, settlement, from, EIGHT, Optional.empty()).isEmpty(), "No morning provisions");
        helper.assertTrue(nearestFood(level, settlement, from, HALF_PAST_THREE, Optional.empty()).isPresent(), "Food inside the window");
        helper.assertTrue(nearestFood(level, settlement, from, EIGHT, Optional.of(pantry)).isPresent(), "The Host still eats its own food");

        TestSettlements.setBlock(helper, new BlockPos(6, 1, 6), ModBlocks.PANTRY_BLOCK.get());
        BlockPos other = helper.absolutePos(new BlockPos(6, 1, 6));
        ((Container) level.getBlockEntity(other)).setItem(0, new ItemStack(Items.BREAD, 8));
        helper.assertTrue(nearestFood(level, settlement, from, EIGHT, Optional.empty()).filter(point -> point.clerk().equals(other)).isPresent(),
                "Another Pantry serves");
        cleanUp(helper, List.of(), host);
    }

    private static Optional<ClerkStorage.FoodPoint> nearestFood(ServerLevel level, Settlement settlement, BlockPos from, long dayTime,
            Optional<BlockPos> own) {
        return ClerkStorage.nearestFood(level, settlement, from, dayTime, own, pos -> true);
    }

    /**
     * The window covers the evening too: a Bard whose window leaves no time for its stage act has none, and a Tavern Host
     * whose window leaves no evening counts for no missed Tavern.
     */
    private static void evening(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.PANTRY_BLOCK.get());
        BlockPos pantry = helper.absolutePos(new BlockPos(1, 1, 1));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(pantry).orElseThrow();
        Settler host = ClerkGameTests.settler(helper, new BlockPos(2, 1, 3), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, pantry, host, ModJobs.TAVERN_HOST.get()) == AssignResult.OK, "Tavern Host");
        Settler guest = ClerkGameTests.settler(helper, new BlockPos(4, 1, 3), data, settlement);
        long day = DayClock.day(level);
        // Music: the Tavern condition holds with a small crowd.
        helper.setBlock(new BlockPos(5, 1, 1), Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, true));

        setWindow(helper, host, 0, OPEN_NOW);
        Tavern.catchUp(level, guest, day - 1);
        helper.assertFalse(guest.getWork().entertainment().tavernPaid(day - 1), "No Tavern without an evening window");
        setWindow(helper, host, 0, CLOSED_NOW);
        Tavern.catchUp(level, guest, day - 1);
        helper.assertTrue(guest.getWork().entertainment().tavernPaid(day - 1), "Paid with a window that covers the evening");

        Settler bard = ClerkGameTests.settler(helper, new BlockPos(6, 1, 3), data, settlement);
        bard.addJob(new SettlerJob(ModJobs.BARD.get(), pantry));
        helper.assertTrue(bard.getWork().dayTimes(day).appointment() != Schedule.Appointment.NONE, "Stage act without a window");
        bard.setJobWindow(pantry, OPEN_NOW);
        helper.assertTrue(bard.getWork().dayTimes(day).appointment().equals(Schedule.Appointment.NONE), "No act outside the window");
        bard.setJobWindow(pantry, Optional.of(new TimeWindow(6, 19)));
        Schedule.Appointment clipped = bard.getWork().dayTimes(day).appointment();
        helper.assertTrue(clipped.equals(new Schedule.Appointment(12500L, 13000L)), "The act ends with the window: " + clipped);
        bard.discard();
        guest.discard();
        cleanUp(helper, List.of(), host);
    }

    /** A window survives saving the settler and the settlement; a switched job starts without one. */
    private static void saved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        Settler clara = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, clerk, clara, ModJobs.CLERK.get()) == AssignResult.OK, "Clerk");
        helper.assertTrue(clara.getJobs().getFirst().window().isEmpty(), "A new job has no window");
        setWindow(helper, clara, 0, CLOSED_NOW);

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        clara.saveWithoutId(output);
        CompoundTag tag = output.buildResult();
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        helper.assertTrue(loaded.getJobs().getFirst().window().equals(CLOSED_NOW), "Lost on the settler: " + loaded.getJobs());

        var saved = Settlement.CODEC.encodeStart(JsonOps.INSTANCE, settlement).getOrThrow();
        Settlement reread = Settlement.CODEC.parse(JsonOps.INSTANCE, saved).getOrThrow();
        SettlementBlock.Assignee assignee = reread.block(clerk).orElseThrow().assignee(clara.getUUID()).orElseThrow();
        helper.assertTrue(assignee.window().equals(CLOSED_NOW), "Lost on the JobBlock: " + assignee);

        clara.replaceJob(clerk, ModJobs.DELIVERYMAN.get());
        helper.assertTrue(clara.getJobs().getFirst().window().isEmpty(), "A switched job has no window");
        loaded.discard();
        cleanUp(helper, List.of(), clara);
    }

    /**
     * The window goes through the settler window: a stranger is refused, so are bad hours and a Guard job. Reordering the
     * list keeps it.
     */
    private static void refused(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.LUMBERJACK_BLOCK.get());
        TestSettlements.setBlock(helper, new BlockPos(4, 1, 1), ModBlocks.GUARD_POST.get());
        BlockPos lumber = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos post = helper.absolutePos(new BlockPos(4, 1, 1));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(lumber).orElseThrow();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        data.updateOrigins(settlement, origins -> origins.withFounder(new Rescuer(founder.getUUID(), "Founder", 0L)));
        Settler settler = ClerkGameTests.settler(helper, new BlockPos(2, 1, 4), data, settlement);
        helper.assertTrue(SettlementWorld.assign(level, lumber, settler, ModJobs.LUMBERJACK.get()) == AssignResult.OK, "Lumberjack");
        helper.assertTrue(SettlementWorld.assign(level, post, settler, ModJobs.GUARD.get()) == AssignResult.OK, "Guard");
        founder.snapTo(settler.getX(), settler.getY(), settler.getZ());
        stranger.snapTo(settler.getX(), settler.getY(), settler.getZ());

        SettlerMenu foreign = new SettlerMenu(1, stranger.getInventory(), settler, SettlerInfo.of(settler));
        helper.assertFalse(foreign.setJobWindow(stranger, 0, CLOSED_NOW), "A stranger is refused");
        SettlerMenu menu = new SettlerMenu(2, founder.getInventory(), settler, SettlerInfo.of(settler));
        for (TimeWindow bad : List.of(new TimeWindow(5, 10), new TimeWindow(10, 10), new TimeWindow(12, 9), new TimeWindow(6, 21))) {
            helper.assertFalse(menu.setJobWindow(founder, 0, Optional.of(bad)), "Refused: " + bad);
        }
        helper.assertFalse(menu.setJobWindow(founder, 1, CLOSED_NOW), "A Guard has no window");
        helper.assertFalse(menu.setJobWindow(founder, 2, CLOSED_NOW), "No such job");
        helper.assertTrue(settler.getJobs().stream().allMatch(job -> job.window().isEmpty()), "Nothing changed: " + settler.getJobs());

        SettlerMenu other = new SettlerMenu(3, founder.getInventory(), settler, SettlerInfo.of(settler));
        helper.assertTrue(menu.setJobWindow(founder, 0, CLOSED_NOW), "The founder sets it");
        helper.assertTrue(menu.getInfo().jobs().getFirst().window().equals(CLOSED_NOW), "The window shows it");
        // A second window still shows the old list; reordering it keeps the window and both jobs.
        other.clickMenuButton(founder, SettlerJobs.MOVE_DOWN);
        helper.assertTrue(settler.getJobs().size() == 2 && settler.getJobs().get(1).window().equals(CLOSED_NOW),
                "Kept on reorder: " + settler.getJobs());
        helper.assertTrue(StationTypeGameTests.block(level, lumber).isAssignee(settler.getUUID()), "Still assigned");
        cleanUp(helper, List.of(), settler);
    }

    /** Catch-up follows the windows: two hours of a day give far less Lumberjack EXP than the whole day. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = CatchUpGameTests.lumberjack(helper, forced);
        SettlerJob job = settler.getJobs().get(0);
        helper.startSequence().thenWaitUntil(() -> {
            settler.getWork().decideNow(level);
            helper.assertFalse(LumberjackGameTests.foundNothing(settler, job),
                    "No scan yet (status " + settler.getWork().status(job.jobBlock()) + ")");
        }).thenExecute(() -> {
            long dayStart = DayClock.day(level) * DayClock.DAY_TICKS;
            setWindow(helper, settler, 0, Optional.of(new TimeWindow(10, 12)));
            int before = exp(settler);
            settler.getWork().setCatchUp(dayStart - 2 * DayClock.DAY_TICKS, dayStart - DayClock.DAY_TICKS);
            CatchUp.runNow(level, List.of(settler));
            int windowed = exp(settler) - before;
            setWindow(helper, settler, 0, Optional.empty());
            before = exp(settler);
            settler.getWork().setCatchUp(dayStart - DayClock.DAY_TICKS, dayStart);
            CatchUp.runNow(level, List.of(settler));
            int whole = exp(settler) - before;
            helper.assertTrue(windowed > 0 && windowed * 3 < whole, "2 of 12 hours: " + windowed + " against " + whole);
            cleanUp(helper, forced, settler);
        });
    }

    private static int exp(Settler settler) {
        var skill = settler.getSkills().get(ModJobs.LUMBERJACK.get());
        return 1000 * skill.level() + skill.exp();
    }
}
