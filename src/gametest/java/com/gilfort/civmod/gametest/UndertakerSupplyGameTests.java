package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Undertaker's supply of Gravestones (vault {@code Jobs/Undertaker.md}, spec #400, ticket #406): a stock of 2 in the
 * storage of the Mortuary, taken from the store of the Home Clerk, asked for when it falls short, and only while the Clerk's switch
 * "Auto supply" is on. The Undertaker never asks for a Totem.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerSupplyGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 7);
    private static final BlockPos STORE = new BlockPos(4, 1, 7);
    private static final UUID CLARA = UUID.fromString("00000000-0000-0000-0000-0000000000c3");
    private static final int STOCK = 2;

    private UndertakerSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "undertaker_supply_fills_the_stock_from_the_clerk", UndertakerSupplyGameTests::fillsTheStock);
            TestFunctions.register(helper, "undertaker_supply_asks_the_clerk_for_two", UndertakerSupplyGameTests::asksForTwo);
            TestFunctions.register(helper, "undertaker_supply_asks_again_below_the_stock", UndertakerSupplyGameTests::asksBelowTheStock);
            TestFunctions.register(helper, "undertaker_supply_orders_end_with_the_job", UndertakerSupplyGameTests::endsWithTheJob);
            TestFunctions.register(helper, "undertaker_supply_needs_auto_supply", UndertakerSupplyGameTests::needsAutoSupply);
            TestFunctions.register(helper, "undertaker_supply_never_asks_for_a_totem", UndertakerSupplyGameTests::neverATotem);
        });
    }

    /** A Mortuary with its Undertaker, and a working Clerk with a store chest in the same settlement. */
    private record Hall(ServiceGameTests.Scene scene, BlockPos mortuary, BlockPos clerk, BlockPos store) {

        Settler undertaker() {
            return scene.performer();
        }

        ServerLevel level() {
            return (ServerLevel) undertaker().level();
        }

        Settlement settlement() {
            return scene.settlement();
        }

        Container mortuaryStorage() {
            return (Container) level().getBlockEntity(mortuary);
        }

        Container storeChest() {
            return (Container) level().getBlockEntity(store);
        }

        int inMortuary() {
            return mortuaryStorage().countItem(ModItems.GRAVESTONE.get());
        }

        int inStore() {
            return storeChest().countItem(ModItems.GRAVESTONE.get());
        }

        void decide() {
            UndertakerFetchGameTests.decide(undertaker());
        }

        /** What the Undertaker asked its Home Clerk for. */
        List<Request> requests() {
            ReservedFor me = ReservedFor.settler(undertaker().getUUID());
            return settlement().requests().stream().filter(request -> request.reservedFor().filter(me::equals).isPresent()).toList();
        }

        void close(GameTestHelper helper) {
            undertaker().discard();
            scene.forced().forEach(chunk -> level().setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.succeed();
        }
    }

    private static Hall hall(GameTestHelper helper, ItemStack... store) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("mortuary"), CivMod.id("undertaker"));
        BlockPos mortuary = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        TestSettlements.setBlock(helper, CLERK, ModBlocks.CLERK_BLOCK.get());
        helper.setBlock(STORE, Blocks.CHEST);
        BlockPos clerk = helper.absolutePos(CLERK);
        BlockPos chest = helper.absolutePos(STORE);
        SettlementData data = SettlementData.get(level);
        helper.assertTrue(JobAssignments.cycleClerkPoint(data, clerk, chest, true, false, Direction.NORTH) == JobAssignments.PointResult.STORAGE,
                "The chest is the store of the Clerk");
        helper.assertTrue(TestAssignments.assign(data, clerk, CLARA, "Clara", scene.settlement().id(), List.of()) == JobAssignments.AssignResult.OK,
                "The Clerk is assigned");
        Container chestContents = (Container) level.getBlockEntity(chest);
        for (int slot = 0; slot < store.length; slot++) {
            chestContents.setItem(slot, store[slot].copy());
        }
        return new Hall(scene, mortuary, clerk, chest);
    }

    private static ItemStack stones(int count) {
        return new ItemStack(ModItems.GRAVESTONE.get(), count);
    }

    private static Predicate<Request> forStones() {
        return request -> request.item().matches(stones(1));
    }

    /** Gravestones in the store of the Home Clerk go to the Mortuary up to the stock of 2, and the rest stays. Nothing is asked for. */
    private static void fillsTheStock(GameTestHelper helper) {
        Hall hall = hall(helper, stones(5));
        helper.startSequence()
                .thenExecute(hall::decide)
                .thenWaitUntil(() -> {
                    hall.decide();
                    helper.assertTrue(hall.inMortuary() == STOCK, "The stock of 2 is in the Mortuary: " + hall.inMortuary());
                })
                .thenExecute(() -> {
                    helper.assertTrue(hall.inStore() == 3, "The rest stays in the store: " + hall.inStore());
                    hall.decide();
                    helper.assertTrue(hall.inMortuary() == STOCK && hall.requests().isEmpty(), "Nothing more is taken or asked for: " + hall.requests());
                    hall.close(helper);
                })
                .thenSucceed();
    }

    /** With an empty store the Undertaker asks its Home Clerk for 2 Gravestones, reserved for itself, and asks only once. */
    private static void asksForTwo(GameTestHelper helper) {
        Hall hall = hall(helper);
        hall.decide();
        List<Request> requests = hall.requests();
        helper.assertTrue(requests.size() == 1 && requests.getFirst().amount() == STOCK && forStones().test(requests.getFirst()),
                "One request for 2 Gravestones: " + requests);
        helper.assertTrue(requests.getFirst().target().equals(Optional.of(hall.clerk())), "It goes to the Home Clerk");
        hall.decide();
        helper.assertTrue(hall.requests().size() == 1 && hall.requests().getFirst().amount() == STOCK, "Nothing is asked twice: " + hall.requests());
        hall.close(helper);
    }

    /** The Undertaker asks again as soon as one stone is gone, for the one it lacks, and not while it has both. */
    private static void asksBelowTheStock(GameTestHelper helper) {
        Hall hall = hall(helper);
        hall.mortuaryStorage().setItem(0, stones(1));
        hall.decide();
        helper.assertTrue(hall.requests().size() == 1 && hall.requests().getFirst().amount() == 1, "One Gravestone is asked for: " + hall.requests());
        hall.mortuaryStorage().setItem(0, stones(STOCK));
        hall.decide();
        helper.assertTrue(hall.requests().isEmpty(), "With the stock full the order ends: " + hall.requests());
        hall.close(helper);
    }

    /** The orders of an Undertaker end with its job. */
    private static void endsWithTheJob(GameTestHelper helper) {
        Hall hall = hall(helper);
        hall.decide();
        helper.assertTrue(hall.requests().size() == 1, "An order is open: " + hall.requests());
        SettlementWorld.unassign(hall.level(), hall.mortuary(), hall.undertaker());
        helper.assertTrue(hall.requests().isEmpty(), "The order ended with the job: " + hall.requests());
        hall.close(helper);
    }

    /** With the switch "Auto supply" of the Clerk off nothing is taken and nothing is asked for. */
    private static void needsAutoSupply(GameTestHelper helper) {
        Hall hall = hall(helper, stones(5));
        JobAssignments.setAutoSupply(SettlementData.get(hall.level()), hall.clerk(), false);
        hall.decide();
        helper.assertTrue(hall.inMortuary() == 0 && hall.inStore() == 5 && hall.requests().isEmpty(),
                "Nothing moves: " + hall.inMortuary() + " / " + hall.inStore() + " / " + hall.requests());
        hall.close(helper);
    }

    /** The Undertaker never takes or asks for a Totem: only what lies in its storage is used. */
    private static void neverATotem(GameTestHelper helper) {
        Hall hall = hall(helper, new ItemStack(Items.TOTEM_OF_UNDYING), stones(STOCK));
        hall.decide();
        helper.assertTrue(hall.storeChest().countItem(Items.TOTEM_OF_UNDYING) == 1 && hall.mortuaryStorage().countItem(Items.TOTEM_OF_UNDYING) == 0,
                "The Totem stays in the store");
        helper.assertTrue(hall.requests().stream().noneMatch(request -> request.item().matches(new ItemStack(Items.TOTEM_OF_UNDYING))),
                "No Totem is asked for: " + hall.requests());
        hall.close(helper);
    }
}
