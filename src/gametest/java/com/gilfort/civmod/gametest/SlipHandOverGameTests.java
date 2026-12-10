package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.item.DeliverySlipItem;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DeliveryOrders;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of handing a Delivery Slip to a Clerk (vault {@code Jobs/Clerk.md}, spec #454, ticket #456): a right click
 * on the settler puts the slip into the Delivery Orders of its post.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SlipHandOverGameTests {

    private static final int LEVEL_ONE_SLOTS = 9;
    private static final BlockPos CLERK_SPOT = new BlockPos(2, 1, 4);
    private static final Vec3 PLAYER_AT = new Vec3(2.5, 1.0, 5.5);

    private SlipHandOverGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "slip_hand_over_filled", SlipHandOverGameTests::filled);
            register(helper, "slip_hand_over_not_filled", SlipHandOverGameTests::notFilled);
            register(helper, "slip_hand_over_full_post", SlipHandOverGameTests::fullPost);
            register(helper, "slip_hand_over_creative", SlipHandOverGameTests::creative);
            register(helper, "slip_hand_over_at_night", SlipHandOverGameTests::atNight);
            register(helper, "slip_hand_over_other_job", SlipHandOverGameTests::otherJob);
            register(helper, "slip_hand_over_job_block", SlipHandOverGameTests::jobBlock);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A settlement with a Clerk JobBlock, a linked chest, a settler working there and a player next to it. */
    private record Counter(BlockPos post, Settler clerk, ServerPlayer player, List<String> overlay) {

        static Counter open(GameTestHelper helper) {
            return open(helper, ModJobs.CLERK.get());
        }

        /** Like {@link #open(GameTestHelper)} with a settler of another Job of the Clerk JobBlock. */
        static Counter open(GameTestHelper helper, Job job) {
            ServerLevel level = helper.getLevel();
            BlockPos post = ClerkGameTests.clerkWithStorage(helper);
            SettlementData data = SettlementData.get(level);
            Settlement settlement = data.settlementAt(post).orElseThrow();
            Settler clerk = ClerkGameTests.settler(helper, CLERK_SPOT, data, settlement);
            helper.assertTrue(TestAssignments.assign(data, post, clerk.getUUID(), "Clara", settlement.id(), List.of(), job)
                    == JobAssignments.AssignResult.OK, "Settler assigned");
            clerk.addJob(new SettlerJob(job, post));
            List<String> overlay = new ArrayList<>();
            ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(PLAYER_AT), message -> { },
                    (Component message) -> overlay.add(message.getString()));
            player.setGameMode(GameType.SURVIVAL);
            return new Counter(post, clerk, player, overlay);
        }

        void rightClick(ItemStack held) {
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            player.interactOn(clerk, InteractionHand.MAIN_HAND, clerk.position());
        }

        ItemStack hand() {
            return player.getItemInHand(InteractionHand.MAIN_HAND);
        }

        ItemStack slot(GameTestHelper helper, int slot) {
            return JobBlockSite.blockAt(helper.getLevel(), post).orElseThrow().orders().slip(slot);
        }

        boolean windowOpen() {
            return player.containerMenu != player.inventoryMenu;
        }

        void close(GameTestHelper helper) {
            clerk.discard();
            TestPlayers.remove(player);
            TestAssignments.unassign(SettlementData.get(helper.getLevel()), post);
            helper.succeed();
        }
    }

    /** A slip that brings bread from the Clerk's store into a chest. */
    private static ItemStack filledSlip(GameTestHelper helper, BlockPos post) {
        BlockPos target = new BlockPos(6, 1, 1);
        helper.setBlock(target, Blocks.CHEST);
        ItemStack stack = new ItemStack(ModItems.DELIVERY_SLIP.get());
        DeliverySlipItem.setSource(helper.getLevel(), stack, post);
        DeliverySlipItem.Result added = DeliverySlipItem.toggleTarget(helper.getLevel(), stack, helper.absolutePos(target));
        helper.assertTrue(added == DeliverySlipItem.Result.TARGET_ADDED, "The slip is filled: " + added);
        stack.set(ModDataComponents.DELIVERY_SLIP.get(), DeliverySlipItem.order(stack).withFilter(List.of(ItemKey.of(Items.BREAD))));
        return stack;
    }

    // ---------------------------------------------------------------- tests

    /** A filled slip goes into the first slot of the post and posts its task; no window opens and nothing is said. */
    private static void filled(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        ItemStack held = filledSlip(helper, counter.post());
        DeliverySlip order = DeliveryOrders.slip(held).orElseThrow();
        counter.rightClick(held);
        helper.assertTrue(DeliveryOrders.slip(counter.slot(helper, 0)).equals(Optional.of(order)),
                "The slip lies in the first slot: " + counter.slot(helper, 0));
        helper.assertTrue(counter.hand().isEmpty(), "The slip left the hand: " + counter.hand());
        helper.assertTrue(!counter.windowOpen(), "No window opens");
        helper.assertTrue(counter.overlay().isEmpty(), "No message: " + counter.overlay());
        Settlement settlement = SettlementData.get(helper.getLevel()).settlementAt(counter.post()).orElseThrow();
        helper.assertTrue(settlement.deliveries().stream().anyMatch(task -> task.slip().isPresent()), "The slip has its task");
        counter.close(helper);
    }

    /** A plain slip and a slip with a source only stay in the hand; the message says why and no window opens. */
    private static void notFilled(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        ItemStack sourceOnly = new ItemStack(ModItems.DELIVERY_SLIP.get());
        DeliverySlipItem.setSource(helper.getLevel(), sourceOnly, counter.post());
        for (ItemStack held : List.of(new ItemStack(ModItems.DELIVERY_SLIP.get()), sourceOnly)) {
            counter.overlay().clear();
            counter.rightClick(held);
            helper.assertTrue(counter.overlay().equals(List.of("Slip has no source or target")), "The message: " + counter.overlay());
            helper.assertTrue(counter.hand().getCount() == 1, "The slip stays in the hand: " + counter.hand());
            helper.assertTrue(counter.slot(helper, 0).isEmpty(), "Nothing went in: " + counter.slot(helper, 0));
            helper.assertTrue(!counter.windowOpen(), "No window opens");
        }
        counter.close(helper);
    }

    /** A level 1 post has nine slots in use: the tenth slip stays in the hand and a message says why. */
    private static void fullPost(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        for (int slot = 0; slot < LEVEL_ONE_SLOTS; slot++) {
            counter.rightClick(filledSlip(helper, counter.post()));
            helper.assertTrue(!counter.slot(helper, slot).isEmpty(), "Slip " + slot + " took the next slot");
        }
        counter.rightClick(filledSlip(helper, counter.post()));
        helper.assertTrue(counter.overlay().equals(List.of("No free slot for slips")), "The message: " + counter.overlay());
        helper.assertTrue(counter.hand().getCount() == 1, "The slip stays in the hand: " + counter.hand());
        helper.assertTrue(counter.slot(helper, LEVEL_ONE_SLOTS).isEmpty(), "A slot not in use stays empty");
        helper.assertTrue(!counter.windowOpen(), "No window opens");
        counter.close(helper);
    }

    /** In creative mode the slip stays in the hand and a copy goes into the post; every copy is an order with its own id. */
    private static void creative(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        counter.player().setGameMode(GameType.CREATIVE);
        ItemStack held = filledSlip(helper, counter.post());
        DeliverySlip order = DeliveryOrders.slip(held).orElseThrow();
        counter.rightClick(held);
        counter.rightClick(counter.hand());
        helper.assertTrue(DeliveryOrders.slip(counter.hand()).equals(Optional.of(order)), "The slip stays in the hand as it was: " + counter.hand());
        DeliverySlip first = DeliveryOrders.slip(counter.slot(helper, 0)).orElseThrow();
        DeliverySlip second = DeliveryOrders.slip(counter.slot(helper, 1)).orElseThrow();
        helper.assertTrue(first.targets().equals(order.targets()) && first.filter().equals(order.filter()), "The copy has the order: " + first);
        helper.assertTrue(!first.id().equals(order.id()) && !second.id().equals(first.id()), "Each slip has its own id");
        Settlement settlement = SettlementData.get(helper.getLevel()).settlementAt(counter.post()).orElseThrow();
        long tasks = settlement.deliveries().stream().filter(task -> task.slip().isPresent()).count();
        helper.assertTrue(tasks == 2, "Each slip has its task: " + tasks);
        counter.close(helper);
    }

    /** Outside the shift, with the Clerk asleep and the player sneaking, the slip goes in all the same. */
    private static void atNight(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        counter.clerk().startSleeping(counter.clerk().blockPosition());
        counter.player().setShiftKeyDown(true);
        counter.rightClick(filledSlip(helper, counter.post()));
        helper.assertTrue(!counter.slot(helper, 0).isEmpty() && counter.hand().isEmpty(), "The slip went in: " + counter.hand());
        helper.assertTrue(!counter.windowOpen(), "No window opens");
        counter.close(helper);
    }

    /**
     * A Deliveryman of the same JobBlock is no Clerk: it keeps its window and the slip stays with the player. The test
     * player's connection has no payload registered, so opening the window fails with the name of that payload.
     */
    private static void otherJob(GameTestHelper helper) {
        Counter counter = Counter.open(helper, ModJobs.DELIVERYMAN.get());
        ItemStack held = filledSlip(helper, counter.post());
        boolean opened = false;
        try {
            counter.rightClick(held);
        } catch (UnsupportedOperationException e) {
            opened = e.getMessage().contains("advanced_open_screen");
        }
        helper.assertTrue(opened || counter.windowOpen(), "The settler window opens");
        helper.assertTrue(counter.hand().getCount() == 1 && counter.slot(helper, 0).isEmpty(), "The slip stays with the player");
        counter.close(helper);
    }

    /** On the Clerk JobBlock itself the slip keeps its gestures: a right click adds a target, a sneaking one sets the source. */
    private static void jobBlock(GameTestHelper helper) {
        Counter counter = Counter.open(helper);
        useOnPost(helper, counter, new ItemStack(ModItems.DELIVERY_SLIP.get()));
        DeliverySlip asTarget = DeliverySlipItem.order(counter.hand());
        helper.assertTrue(asTarget.targets().equals(List.of(counter.post())), "The post is a target: " + asTarget);
        counter.player().setShiftKeyDown(true);
        useOnPost(helper, counter, counter.hand());
        DeliverySlip asSource = DeliverySlipItem.order(counter.hand());
        helper.assertTrue(asSource.source().equals(Optional.of(counter.post())), "The post is the source: " + asSource);
        helper.assertTrue(counter.slot(helper, 0).isEmpty(), "Nothing went into the post: " + counter.slot(helper, 0));
        counter.close(helper);
    }

    private static void useOnPost(GameTestHelper helper, Counter counter, ItemStack held) {
        counter.player().setItemInHand(InteractionHand.MAIN_HAND, held);
        counter.player().gameMode.useItemOn(counter.player(), helper.getLevel(), held, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(counter.post()), Direction.UP, counter.post(), false));
    }
}
