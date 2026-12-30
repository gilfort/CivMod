package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements.Progress;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.StudyMaterialSwitch;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.nbt.NbtOps;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the supply of the Researcher's materials (vault {@code Jobs/Researcher.md}, ticket #541): a Home Clerk
 * without a Deliveryman, so the Researcher carries the material to its desk itself.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ResearcherSupplyGameTests {

    private static final BlockPos STORE = new BlockPos(4, 1, 1);
    private static final BlockPos DESK = new BlockPos(1, 1, 8);
    private static final BlockPos FAR_CORNER = new BlockPos(8, 1, 12);
    private static final long DAY = 24_000L;

    private ResearcherSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "researcher_supply_from_store", ResearcherSupplyGameTests::fromStore);
            register(helper, "researcher_supply_renamed", ResearcherSupplyGameTests::renamed);
            register(helper, "researcher_supply_catch_up", ResearcherSupplyGameTests::catchUp);
            register(helper, "researcher_supply_nothing_left", ResearcherSupplyGameTests::nothingLeft);
            register(helper, "researcher_supply_switched_off", ResearcherSupplyGameTests::switchedOff);
            register(helper, "researcher_supply_switch_ends_order", ResearcherSupplyGameTests::switchEndsOrder);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Desk empty, store full: each kind is brought up to its stock, a written book stays in the store. */
    private static void fromStore(GameTestHelper helper) {
        ItemStack written = new ItemStack(Items.WRITABLE_BOOK);
        written.set(DataComponents.WRITABLE_BOOK_CONTENT, new WritableBookContent(List.of(Filterable.passThrough("My notes"))));
        Library library = library(helper, written, new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.WRITABLE_BOOK, 1),
                new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.WRITABLE_BOOK, 1),
                new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.WRITABLE_BOOK, 1),
                new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.BOOK, 20), new ItemStack(Items.PAPER, 40));
        library.decide();
        helper.assertValueEqual(library.atDesk(Items.WRITABLE_BOOK), 8, "Books and quill at the desk");
        helper.assertValueEqual(library.atDesk(Items.BOOK), 16, "Books at the desk");
        helper.assertValueEqual(library.atDesk(Items.PAPER), 32, "Paper at the desk");
        helper.assertValueEqual(count(helper, DESK, stack -> stack.has(DataComponents.WRITABLE_BOOK_CONTENT)
                && !stack.get(DataComponents.WRITABLE_BOOK_CONTENT).pages().isEmpty()), 0, "The written book is not fetched");
        library.close();
        helper.succeed();
    }

    /** Renamed books lie first in the store: they are passed over, the plain ones are fetched and the rest is asked for. */
    private static void renamed(GameTestHelper helper) {
        ItemStack named = new ItemStack(Items.BOOK, 20);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("My diary"));
        Library library = library(helper, named, new ItemStack(Items.BOOK, 3));
        library.decide();
        library.decide();
        helper.assertValueEqual(library.atDesk(Items.BOOK), 3, "Only the plain books at the desk");
        helper.assertValueEqual(count(helper, STORE, stack -> stack.has(DataComponents.CUSTOM_NAME)), 20, "Renamed books stay in the store");
        helper.assertValueEqual(library.asked(Items.BOOK), 13, "Books asked for");
        library.close();
        helper.succeed();
    }

    /** A missed day keeps being supplied from the store, so it studies more than the desk holds at its start. */
    private static void catchUp(GameTestHelper helper) {
        Library library = library(helper, new ItemStack(Items.NETHER_BRICK, 40));
        ServerLevel level = helper.getLevel();
        long clock = level.getOverworldClockTime();
        library.researcher.getWork().setCatchUp(clock - DAY, clock);
        CatchUp.runNow(level, List.of(library.researcher));
        // The gametest material (stock 4): far more than 4 are used up in a day.
        int left = count(helper, STORE, stack -> stack.is(Items.NETHER_BRICK)) + library.atDesk(Items.NETHER_BRICK);
        helper.assertTrue(left < 30, "Nether bricks left: " + left);
        library.close();
        helper.succeed();
    }

    /** A switched-off kind is neither fetched nor studied, also a data pack's kind; the switch is saved with the block. */
    private static void switchedOff(GameTestHelper helper) {
        Library library = library(helper, new ItemStack(Items.WRITABLE_BOOK, 1), new ItemStack(Items.NETHER_BRICK, 4));
        ServerLevel level = helper.getLevel();
        put(helper, DESK, new ItemStack(Items.WRITABLE_BOOK, 1));
        helper.assertTrue(StudyMaterialSwitch.set(level, library.desk, Items.WRITABLE_BOOK, false), "Switched off");
        helper.assertTrue(StudyMaterialSwitch.set(level, library.desk, Items.NETHER_BRICK, false), "Data pack kind switched off");
        library.decide();
        helper.assertValueEqual(library.atDesk(Items.NETHER_BRICK), 0, "Not fetched");
        helper.assertValueEqual(count(helper, STORE, stack -> stack.is(Items.WRITABLE_BOOK)), 1, "Stays in the store");
        helper.assertValueEqual(library.researcher.getWork().status(library.desk), JobStatus.MISSING_INPUTS, "Nothing to study");
        SettlementBlock block = SettlementData.get(level).settlementAt(library.desk).orElseThrow().block(library.desk).orElseThrow();
        SettlementBlock loaded = SettlementBlock.CODEC.encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), block)
                .flatMap(tag -> SettlementBlock.CODEC.parse(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), tag))
                .getOrThrow();
        helper.assertTrue(!loaded.studies(Items.WRITABLE_BOOK) && loaded.studies(Items.BOOK), "Saved with the block");
        helper.assertTrue(StudyMaterialSwitch.set(level, library.desk, Items.NETHER_BRICK, true), "Switched on again");
        library.decide();
        helper.assertValueEqual(library.atDesk(Items.NETHER_BRICK), 4, "Fetched again");
        helper.assertValueEqual(library.researcher.getWork().status(library.desk), JobStatus.STUDYING, "Studies it");
        library.close();
        helper.succeed();
    }

    /** What was asked for is given up when its kind is switched off, and not asked for again. */
    private static void switchEndsOrder(GameTestHelper helper) {
        Library library = library(helper);
        library.decide();
        helper.assertTrue(library.asked(Items.PAPER) == 32, "Paper asked for: " + library.requests());
        StudyMaterialSwitch.set(helper.getLevel(), library.desk, Items.PAPER, false);
        helper.assertTrue(library.asked(Items.PAPER) == 0, "Given up: " + library.requests());
        helper.assertTrue(library.asked(Items.BOOK) == 16, "The other orders stay: " + library.requests());
        library.decide();
        helper.assertTrue(library.asked(Items.PAPER) == 0, "Not asked again: " + library.requests());
        library.close();
        helper.succeed();
    }

    /** With nothing left to research, nothing is ordered and what was asked for is given up. */
    private static void nothingLeft(GameTestHelper helper) {
        Library library = library(helper);
        library.decide();
        helper.assertTrue(library.asked(Items.PAPER) == 32, "Paper asked for: " + library.requests());
        for (Identifier id : Improvements.forJob(ModJobs.RESEARCHER.get()).keySet()) {
            library.researcher.getImprovements().set(ModJobs.RESEARCHER.get(), id, new Progress(3, 0, 0));
        }
        library.decide();
        helper.assertTrue(library.requests().isEmpty(), "Nothing on order: " + library.requests());
        library.close();
        helper.succeed();
    }

    /** A working Clerk with its store and, some blocks away, a Researcher at its desk. */
    record Library(GameTestHelper helper, BlockPos desk, Settler researcher, List<long[]> forced) {

        ReservedFor me() {
            return ReservedFor.settler(researcher.getUUID());
        }

        int atDesk(Item item) {
            return count(helper, DESK, stack -> stack.is(item));
        }

        List<Request> requests() {
            return SettlementData.get(helper.getLevel()).settlementAt(desk).orElseThrow().requests().stream()
                    .filter(request -> request.reservedFor().filter(me()::equals).isPresent()).toList();
        }

        int asked(Item item) {
            return requests().stream().filter(request -> request.item().item() == item).mapToInt(Request::amount).sum();
        }

        void decide() {
            researcher.getWork().decideNow(helper.getLevel());
        }

        void close() {
            researcher.discard();
            forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        }
    }

    static Library library(GameTestHelper helper, ItemStack... store) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FAR_CORNER);
        BlockPos clerk = StockRuleGameTests.workingClerk(helper);
        put(helper, STORE, store);
        for (int x = 0; x <= FAR_CORNER.getX(); x++) {
            for (int z = 0; z <= FAR_CORNER.getZ(); z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, DESK, ModBlocks.RESEARCHER_BLOCK.get());
        BlockPos desk = helper.absolutePos(DESK);
        helper.assertTrue(SettlementData.get(level).settlementAt(clerk).isPresent(), "Settlement");
        Settler settler = GathererGameTests.settler(helper, desk, new BlockPos(2, 1, 7), "Scholar");
        settler.getFood().setLevel(20);
        settler.getFood().setMorningDay(Math.floorDiv(level.getOverworldClockTime(), DAY));
        helper.assertTrue(SettlementWorld.assign(level, desk, settler, ModJobs.RESEARCHER.get()) == JobAssignments.AssignResult.OK,
                "Researcher assigned");
        return new Library(helper, desk, settler, forced);
    }

    private static void put(GameTestHelper helper, BlockPos chest, ItemStack... stacks) {
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chest));
        for (ItemStack stack : stacks) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                if (container.getItem(slot).isEmpty()) {
                    container.setItem(slot, stack.copy());
                    break;
                }
            }
        }
    }

    static int count(GameTestHelper helper, BlockPos chest, java.util.function.Predicate<ItemStack> kind) {
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chest));
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (kind.test(container.getItem(slot))) {
                count += container.getItem(slot).getCount();
            }
        }
        return count;
    }
}
