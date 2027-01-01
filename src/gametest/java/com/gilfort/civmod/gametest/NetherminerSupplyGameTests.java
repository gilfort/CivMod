package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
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
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of a Netherminer's Fire Resistance potions (vault {@code Jobs/Netherminer.md}, spec #575, ticket #578): up to
 * three are taken from the collect inventory, and with none there they are ordered at the Home Clerk.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherminerSupplyGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 7);
    private static final BlockPos STORE = new BlockPos(4, 1, 8);
    private static final UUID CLARA = UUID.fromString("00000000-0000-0000-0000-0000000000c5");
    private static final int CARRIED = 3;

    private NetherminerSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "netherminer_potion_taken", NetherminerSupplyGameTests::taken);
            TestFunctions.register(helper, "netherminer_potion_ordered", NetherminerSupplyGameTests::ordered);
            TestFunctions.register(helper, "netherminer_potion_from_store", NetherminerSupplyGameTests::fromStore);
            TestFunctions.register(helper, "netherminer_potion_needs_auto_supply", NetherminerSupplyGameTests::needsAutoSupply);
        });
    }

    private static ItemStack potion() {
        return PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE);
    }

    private static int carried(Settler settler) {
        return settler.getInventory().countItem(Items.POTION);
    }

    private static Container container(GameTestHelper helper, BlockPos pos) {
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(pos));
    }

    private static int potionsIn(GameTestHelper helper, BlockPos pos) {
        return container(helper, pos).countItem(Items.POTION);
    }

    /** What the settler asked a Clerk for. */
    private static List<Request> requests(GameTestHelper helper, Settler settler) {
        Settlement settlement = SettlementData.get(helper.getLevel()).settlementAt(helper.absolutePos(NetherminerGameTests.FIRST_BLOCK))
                .orElseThrow();
        ReservedFor me = ReservedFor.settler(settler.getUUID());
        return settlement.requests().stream().filter(request -> request.reservedFor().filter(me::equals).isPresent()).toList();
    }

    /** A Clerk of the Netherminer's settlement with a store chest that holds the stacks. */
    private static void clerk(GameTestHelper helper, ItemStack... store) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, CLERK, ModBlocks.CLERK_BLOCK.get());
        helper.setBlock(STORE, Blocks.CHEST);
        BlockPos clerk = helper.absolutePos(CLERK);
        SettlementData data = SettlementData.get(level);
        helper.assertTrue(JobAssignments.cycleClerkPoint(data, clerk, helper.absolutePos(STORE), true, false, Direction.NORTH)
                == JobAssignments.PointResult.STORAGE, "The chest is the store of the Clerk");
        Settlement settlement = data.settlementAt(clerk).orElseThrow();
        helper.assertTrue(TestAssignments.assign(data, clerk, CLARA, "Clara", settlement.id(), List.of()) == JobAssignments.AssignResult.OK,
                "The Clerk is assigned");
        for (int slot = 0; slot < store.length; slot++) {
            container(helper, STORE).setItem(slot, store[slot].copy());
        }
    }

    /** It takes three potions from its block before it leaves, leaves the rest, and drinks one at the first hit. */
    private static void taken(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Brew");
        for (int slot = 0; slot < CARRIED + 2; slot++) {
            container(helper, NetherminerGameTests.FIRST_BLOCK).setItem(slot, potion());
        }
        settler.getWork().forceNetherDamage(4);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isInNether(), "Behind the portal"))
                .thenExecute(() -> helper.assertTrue(carried(settler) == CARRIED && potionsIn(helper, NetherminerGameTests.FIRST_BLOCK) == 2,
                        "Takes three: " + carried(settler) + " / " + potionsIn(helper, NetherminerGameTests.FIRST_BLOCK)))
                .thenWaitUntil(() -> helper.assertTrue(settler.getHealth() < settler.getMaxHealth(), "Hit after an hour"))
                .thenExecute(() -> {
                    helper.assertTrue(settler.getHealth() == settler.getMaxHealth() - 2 && carried(settler) == CARRIED - 1,
                            "Halved by one potion: " + settler.getHealth() + ", " + carried(settler) + " left");
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** With no potion at hand it asks its Home Clerk for three, leaves anyway, and the order ends with the job. */
    private static void ordered(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Dry");
        clerk(helper);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isInNether(), "Leaves without a potion"))
                .thenExecute(() -> {
                    List<Request> asked = requests(helper, settler);
                    helper.assertTrue(asked.size() == 1 && asked.getFirst().amount() == CARRIED && asked.getFirst().item().matches(potion()),
                            "Asks for three Fire Resistance potions: " + asked);
                    settler.removeJob(helper.absolutePos(NetherminerGameTests.FIRST_BLOCK));
                    helper.assertTrue(requests(helper, settler).isEmpty(), "The order ends with the job: " + requests(helper, settler));
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** Potions in the Home Clerk's store reach the collect inventory and go along. */
    private static void fromStore(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Stocked");
        clerk(helper, potion(), potion(), potion(), potion());
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(carried(settler) == CARRIED, "Carries three: " + carried(settler)))
                .thenExecute(() -> {
                    helper.assertTrue(potionsIn(helper, STORE) == 1 && requests(helper, settler).isEmpty(),
                            "One stays, nothing is asked for: " + potionsIn(helper, STORE) + " / " + requests(helper, settler));
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }

    /** With the switch "Auto supply" off nothing is taken from the store and nothing is asked for. */
    private static void needsAutoSupply(GameTestHelper helper) {
        List<long[]> forced = NetherminerGameTests.ground(helper, true);
        Settler settler = NetherminerGameTests.netherminer(helper, NetherminerGameTests.FIRST_BLOCK, "Frugal");
        clerk(helper, potion());
        JobAssignments.setAutoSupply(SettlementData.get(helper.getLevel()), helper.absolutePos(CLERK), false);
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().isInNether(), "Leaves anyway"))
                .thenExecute(() -> {
                    helper.assertTrue(potionsIn(helper, STORE) == 1 && carried(settler) == 0 && requests(helper, settler).isEmpty(),
                            "Nothing moves: " + requests(helper, settler));
                    NetherminerGameTests.finish(helper, forced, settler);
                })
                .thenSucceed();
    }
}
