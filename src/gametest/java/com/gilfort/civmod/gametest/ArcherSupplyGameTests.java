package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the arrow supply of the Archer (vault {@code Jobs/Archer.md}, spec #425, ticket #432).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArcherSupplyGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos CLERKS_POST = new BlockPos(1, 1, 13);

    private ArcherSupplyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "archer_orders_arrows", ArcherSupplyGameTests::ordersArrows);
            register(helper, "archer_refills_arrows", ArcherSupplyGameTests::refills);
            register(helper, "archer_special_arrows_first", ArcherSupplyGameTests::specialFirst);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A Guard Post with the Archer unlocked and a settler working it as one, with a bow on its belt. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper) {
        ServiceGameTests.Scene guard = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        BlockPos post = helper.absolutePos(POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        helper.assertTrue(SettlementWorld.switchJob(helper.getLevel(), post, guard.performer(), CivModJobs.ARCHER.get()), "It is an Archer");
        guard.performer().getInventory().setItem(Settler.BELT_START, new ItemStack(Items.BOW));
        return guard;
    }

    private static ItemStack offhand(Settler settler) {
        return settler.getInventory().getItem(Settler.OFFHAND);
    }

    private static boolean holds(Settler settler, Item item, int count) {
        return offhand(settler).is(item) && offhand(settler).getCount() == count;
    }

    private static int stored(JobBlockEntity storage, Item item) {
        int count = 0;
        for (int slot = 0; slot < storage.getContainerSize(); slot++) {
            if (storage.getItem(slot).is(item)) {
                count += storage.getItem(slot).getCount();
            }
        }
        return count;
    }

    private static ItemStack slowArrows(int count) {
        ItemStack arrows = new ItemStack(Items.TIPPED_ARROW, count);
        arrows.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.SLOWNESS));
        return arrows;
    }

    private static List<Request> asked(Settlement settlement, Settler settler) {
        return settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(settler.getUUID())::equals).isPresent())
                .toList();
    }

    private static boolean shows(Settler settler, ThoughtBubble bubble, Item icon) {
        return settler.getWork().recentThoughts().stream().anyMatch(show -> show.bubble() == bubble && show.on() && show.icon() == icon);
    }

    // ---------------------------------------------------------------- tests

    /**
     * With a sword but neither bow nor arrows it shows both bubbles and asks the Home Clerk for one bow and 64 plain arrows. The
     * tipped arrows in the Clerk's store stay there. The requests end with the Job.
     */
    private static void ordersArrows(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(slowArrows(10)));
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        TestSettlements.setBlock(helper, CLERKS_POST, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(CLERKS_POST);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "Archer unlocked");
        Settler archer = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Archer",
                CivModJobs.ARCHER.get());
        archer.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        archer.getWork().restoreToolNeeds(List.of());
        archer.getWork().decideNow(level);
        archer.getWork().decideNow(level);

        helper.assertTrue(shows(archer, ThoughtBubble.NO_ARROWS, Items.ARROW), "The no arrows bubble: " + archer.getWork().recentThoughts());
        helper.assertTrue(shows(archer, ThoughtBubble.NO_TOOL, Items.BOW), "Next to the one for the bow: " + archer.getWork().recentThoughts());
        List<String> requests = asked(settlement, archer).stream().map(request -> request.amount() + " " + request.item().item()).sorted().toList();
        helper.assertValueEqual(requests, List.of("1 minecraft:bow", "64 minecraft:arrow"), "One request each");
        helper.assertValueEqual(ToolSupplyGameTests.free(level, clerk, Items.TIPPED_ARROW), 10, "Tipped arrows left in the Clerk's store");

        archer.getInventory().setItem(Settler.BELT_START + 1, new ItemStack(Items.BOW));
        archer.getWork().decideNow(level);
        helper.assertTrue(archer.getWork().status(post) == JobStatus.GUARDING, "With a bow it is on duty: " + archer.getWork().status(post));
        archer.removeJob(post);
        helper.assertTrue(asked(settlement, archer).isEmpty(), "No request without the Job: " + asked(settlement, archer));
        ToolSupplyGameTests.finish(helper, archer);
    }

    /**
     * With 32 arrows it stays on duty; with 31 it goes to the collect inventory and fills up to 64. A settler that becomes a Guard
     * keeps them.
     */
    private static void refills(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        JobBlockEntity storage = helper.getBlockEntity(POST, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.ARROW, 64));
        archer.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, 32));
        archer.getWork().decideNow(level);
        helper.assertTrue(archer.getWork().status(post) == JobStatus.GUARDING, "32 are enough: " + archer.getWork().status(post));
        offhand(archer).shrink(1);
        archer.getWork().decideNow(level);
        helper.assertTrue(archer.getWork().status(post) == JobStatus.FETCHING_TOOL, "31 are not: " + archer.getWork().status(post));

        helper.succeedWhen(() -> {
            helper.assertTrue(holds(archer, Items.ARROW, 64), "Filled to 64: " + offhand(archer));
            helper.assertValueEqual(stored(storage, Items.ARROW), 31, "Only what was missing is taken");
            archer.replaceJob(post, scene.job());
            archer.getWork().decideNow(level);
            helper.assertTrue(holds(archer, Items.ARROW, 64), "A Guard keeps the arrows: " + offhand(archer));
            ServiceGameTests.cleanUp(level, scene);
        });
    }

    /**
     * Its supply trip takes the tipped arrows and puts the plain ones back. While it holds tipped arrows, plain ones are not added.
     * It shoots the tipped ones to the last, with their effect, and takes the plain ones at once, without the hour's wait.
     */
    private static void specialFirst(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        BlockPos post = helper.absolutePos(POST);
        JobBlockEntity storage = helper.getBlockEntity(POST, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.ARROW, 20));
        storage.setItem(1, slowArrows(2));
        archer.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, 10));
        archer.getWork().decideNow(level);
        Creeper[] target = new Creeper[1];
        boolean[] slowed = {false};
        helper.onEachTick(() -> slowed[0] |= target[0] != null && target[0].hasEffect(MobEffects.SLOWNESS));

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(holds(archer, Items.TIPPED_ARROW, 2), "The tipped arrows: " + offhand(archer)))
                .thenExecute(() -> {
                    helper.assertValueEqual(stored(storage, Items.ARROW), 30, "The plain ones are back");
                    archer.getWork().decideNow(level);
                    helper.assertTrue(archer.getWork().status(post) == JobStatus.GUARDING, "No trip for plain ones: "
                            + archer.getWork().status(post));
                    helper.assertTrue(holds(archer, Items.TIPPED_ARROW, 2), "Still the tipped ones: " + offhand(archer));
                    target[0] = GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, new BlockPos(11, 1, 2));
                })
                .thenWaitUntil(() -> helper.assertFalse(target[0].isAlive(), "The creeper dies: " + offhand(archer)))
                .thenWaitUntil(() -> helper.assertTrue(offhand(archer).is(Items.ARROW) && stored(storage, Items.ARROW) == 0,
                        "It fetched the plain ones: " + offhand(archer)))
                .thenExecute(() -> {
                    helper.assertTrue(slowed[0], "The tipped arrows slowed it");
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }
}
