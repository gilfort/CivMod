package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.luxury.LuxuryLife;
import com.gilfort.civmod.luxury.LuxuryTooltip;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the luxury need, the possessions (vault {@code Systems/Needs.md}, decisions of 2026-12-28). The seam is the three
 * luxury slots of a settler and the score its Needs tab shows.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class LuxuryPossessionGameTests {

    private LuxuryPossessionGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "luxury_possession_score", LuxuryPossessionGameTests::score);
            register(helper, "luxury_possession_window", LuxuryPossessionGameTests::window);
            register(helper, "luxury_possession_days", LuxuryPossessionGameTests::days);
            register(helper, "luxury_possession_missed_days", LuxuryPossessionGameTests::missedDays);
            register(helper, "luxury_possession_catch_up", LuxuryPossessionGameTests::catchUp);
            register(helper, "luxury_possession_death", LuxuryPossessionGameTests::death);
            register(helper, "luxury_possession_tooltip", LuxuryPossessionGameTests::daysTooltip);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A tier 3 settler without a bed, so only its possessions count. */
    private static Settler settler(GameTestHelper helper, BlockPos jobBlock) {
        return NeedTierGameTests.hungry(helper, jobBlock, ModJobs.LUMBERJACK.get(), 45);
    }

    private static BlockPos jobBlock(GameTestHelper helper) {
        return NeedTierGameTests.place(helper, new BlockPos(1, 1, 1), ModJobs.LUMBERJACK.get(), 3);
    }

    /** The score the Needs tab shows now. */
    private static int score(Settler settler, ServerLevel level) {
        return settler.getWork().needsReport(level).rows().stream()
                .filter(row -> row.tier() == 3 && ((TranslatableContents) row.name().getContents()).getKey().equals("civmod.need.luxury"))
                .map(row -> (Integer) ((TranslatableContents) row.detail().getContents()).getArgs()[0]).findFirst().orElseThrow();
    }

    private static String tooltip(Settler settler, ServerLevel level) {
        return settler.getWork().needsReport(level).rows().stream()
                .filter(row -> row.tier() == 3 && ((TranslatableContents) row.name().getContents()).getKey().equals("civmod.need.luxury"))
                .map(row -> row.tooltip().getString()).findFirst().orElseThrow();
    }

    private static void put(Settler settler, int slot, Item item) {
        settler.getInventory().setItem(Settler.LUXURY_START + slot, new ItemStack(item));
    }

    /** Each group gives 2 once, at once when a slot changes. */
    private static void score(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        helper.assertTrue(score(settler, level) == 0, "Empty slots: 0");
        put(settler, 0, Items.GOLD_INGOT);
        helper.assertTrue(score(settler, level) == 2, "An ornament: 2");
        put(settler, 1, Items.AMETHYST_SHARD);
        helper.assertTrue(score(settler, level) == 2, "A second ornament adds nothing");
        put(settler, 1, Items.WRITTEN_BOOK);
        put(settler, 2, Items.PUMPKIN_PIE);
        helper.assertTrue(score(settler, level) == 6, "Ornament, book and food: 6");
        String tooltip = tooltip(settler, level);
        helper.assertTrue(tooltip.contains("Possessions: 6/6") && tooltip.contains("Good food: 2/2") && tooltip.contains("Ornament: 2/2"),
                "The tooltip names the groups: " + tooltip);
        settler.getInventory().setItem(Settler.LUXURY_START, ItemStack.EMPTY);
        helper.assertTrue(score(settler, level) == 4, "Taken out: at once 4");
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    private static Slot slot(SettlerMenu menu, int containerSlot) {
        return menu.slots.stream().filter(slot -> !(slot.container instanceof Inventory) && slot.getContainerSlot() == containerSlot).findFirst()
                .orElseThrow();
    }

    private static SettlerMenu open(OwnershipPlayer player, Settler settler) {
        player.snapTo(settler.getX(), settler.getY(), settler.getZ());
        SettlerMenu menu = new SettlerMenu(1, player.getInventory(), settler, SettlerInfo.of(settler));
        menu.setActiveTab(SettlerMenu.TAB_INVENTORY);
        player.containerMenu = menu;
        return menu;
    }

    /** The window's three slots take luxury items only, one each, by hand and by shift-click; a child's take none. */
    private static void window(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        OwnershipPlayer player = OwnershipPlayer.of(helper, "member");
        SettlerMenu menu = open(player, settler);
        Slot first = slot(menu, Settler.LUXURY_START);
        for (int i = 0; i < Settler.LUXURY_SIZE; i++) {
            Slot luxury = slot(menu, Settler.LUXURY_START + i);
            helper.assertTrue(luxury.isActive() && luxury.mayPlace(new ItemStack(Items.CAKE)) && !luxury.mayPlace(new ItemStack(Items.BREAD))
                    && luxury.getMaxStackSize() == 1, "Luxury slot " + i);
        }
        player.getInventory().setItem(9, new ItemStack(Items.GOLD_INGOT, 3));
        Slot held = menu.slots.stream().filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == 9).findFirst().orElseThrow();
        menu.quickMoveStack(player, held.index);
        helper.assertTrue(first.getItem().is(Items.GOLD_INGOT) && first.getItem().getCount() == 1, "One ingot in a luxury slot: " + first.getItem());
        helper.assertTrue(score(settler, level) == 2, "Counts at once");
        menu.quickMoveStack(player, first.index);
        helper.assertTrue(first.getItem().isEmpty() && player.getInventory().countItem(Items.GOLD_INGOT) == 1 + 2, "Taken out again");
        helper.assertTrue(score(settler, level) == 0, "Gone at once");
        // A group counts once, so shift-click puts one item of it in a luxury slot, not the whole stack.
        player.getInventory().setItem(9, new ItemStack(Items.GOLD_INGOT, 3));
        menu.quickMoveStack(player, held.index);
        helper.assertTrue(first.getItem().is(Items.GOLD_INGOT) && slot(menu, Settler.LUXURY_START + 1).getItem().isEmpty()
                && slot(menu, Settler.LUXURY_START + 2).getItem().isEmpty(), "One ingot, the other slots stay empty");
        menu.quickMoveStack(player, held.index);
        helper.assertTrue(slot(menu, Settler.LUXURY_START + 1).getItem().isEmpty(), "The group is owned: not into a luxury slot");
        player.getInventory().setItem(10, new ItemStack(Items.BOOK));
        menu.quickMoveStack(player, menu.slots.stream().filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == 10)
                .findFirst().orElseThrow().index);
        helper.assertTrue(slot(menu, Settler.LUXURY_START + 1).getItem().is(Items.BOOK), "Another group gets a slot");

        Settlement settlement = SettlementData.get(level).settlementAt(jobBlock).orElseThrow();
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, new BlockPos(2, 1, 2));
        SettlerMenu childMenu = open(player, child);
        helper.assertFalse(slot(childMenu, Settler.LUXURY_START).mayPlace(new ItemStack(Items.CAKE)), "A child owns no luxury");
        child.discard();
        TestPlayers.remove(player);
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    private static long today(ServerLevel level) {
        return DayClock.day(level.getOverworldClockTime());
    }

    private static ItemStack held(Settler settler, int slot) {
        return settler.getInventory().getItem(Settler.LUXURY_START + slot);
    }

    /** The mornings of the days {@code from} to {@code to} after today. */
    private static void mornings(Settler settler, ServerLevel level, int from, int to) {
        for (int day = from; day <= to; day++) {
            settler.getWork().checkNeedsNow(level, today(level) + day);
        }
    }

    /** The days tooltip line of an item: its translation key, followed by its number if it has one; empty for no line. */
    private static String daysLine(ItemStack stack) {
        return LuxuryTooltip.daysLeftLine(stack).map(line -> (TranslatableContents) line.getContents())
                .map(line -> line.getKey() + (line.getArgs().length == 0 ? "" : " " + line.getArgs()[0])).orElse("");
    }

    /**
     * An item that has been in a luxury slot tells its days left, also after it was taken out; a fresh one and an ornament tell
     * nothing.
     */
    private static void daysTooltip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        helper.assertTrue(daysLine(new ItemStack(Items.CAKE)).isEmpty(), "A fresh cake has no line");
        put(settler, 0, Items.CAKE);
        put(settler, 1, Items.GOLD_INGOT);
        mornings(settler, level, 0, 0);
        helper.assertTrue(daysLine(held(settler, 0)).equals("civmod.tooltip.luxury_days_left 3"), "Put in: " + daysLine(held(settler, 0)));
        helper.assertTrue(daysLine(held(settler, 1)).isEmpty(), "An ornament has no line: " + daysLine(held(settler, 1)));
        mornings(settler, level, 1, 2);
        ItemStack cake = held(settler, 0).copy();
        settler.getInventory().setItem(Settler.LUXURY_START, ItemStack.EMPTY);
        helper.assertTrue(daysLine(cake).equals("civmod.tooltip.luxury_day_left"), "Taken out on its last day: " + daysLine(cake));
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /**
     * Food lasts 3 days and a book 10, then they vanish; an ornament stays. A day outside a slot does not count: an item put
     * back loses its next day on the morning after.
     */
    private static void days(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        // Yesterday's morning check ran without it: the cake was taken out three days ago with 2 days left.
        settler.getWork().setLuxury(settler.getWork().luxury().agedOn(today(level) - 1));
        ItemStack cake = new ItemStack(Items.CAKE);
        cake.set(ModDataComponents.LUXURY_LIFE.get(), new LuxuryLife(2, today(level) - 3));
        settler.getInventory().setItem(Settler.LUXURY_START, cake);
        put(settler, 1, Items.BOOK);
        put(settler, 2, Items.GOLD_INGOT);
        mornings(settler, level, 0, 0);
        helper.assertTrue(held(settler, 0).get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 2, "No day lost on the day it comes back: " + held(settler, 0));
        mornings(settler, level, 1, 1);
        helper.assertTrue(held(settler, 0).get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 1, "1 day left: " + held(settler, 0));
        mornings(settler, level, 2, 2);
        helper.assertTrue(held(settler, 0).isEmpty() && score(settler, level) == 4, "The cake is gone: " + score(settler, level));
        mornings(settler, level, 3, 9);
        helper.assertFalse(held(settler, 1).isEmpty(), "The book has a day left");
        mornings(settler, level, 10, 30);
        helper.assertTrue(held(settler, 1).isEmpty(), "The book is gone");
        helper.assertTrue(held(settler, 2).is(Items.GOLD_INGOT) && !held(settler, 2).has(ModDataComponents.LUXURY_LIFE.get())
                && score(settler, level) == 2, "The ingot stays: " + held(settler, 2));
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** Mornings the settler was not there for count all at once. */
    private static void missedDays(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        mornings(settler, level, 0, 0);
        put(settler, 0, Items.CAKE);
        put(settler, 1, Items.BOOK);
        mornings(settler, level, 5, 5);
        helper.assertTrue(held(settler, 0).isEmpty(), "Five days later the cake is gone");
        helper.assertTrue(held(settler, 1).get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 5, "The book: " + held(settler, 1));
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** Catch-up ages the items day by day. */
    private static void catchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        long dayStart = Math.floorDiv(level.getOverworldClockTime(), DayClock.DAY_TICKS) * DayClock.DAY_TICKS;
        put(settler, 0, Items.CAKE);
        put(settler, 1, Items.BOOK);
        // As if both had been put in before the settler was left alone four days ago.
        long then = today(level) - 4;
        held(settler, 0).set(ModDataComponents.LUXURY_LIFE.get(), new LuxuryLife(3, then));
        held(settler, 1).set(ModDataComponents.LUXURY_LIFE.get(), new LuxuryLife(10, then));
        settler.getWork().setLuxury(settler.getWork().luxury().agedOn(then));
        settler.getWork().setCatchUp(dayStart - 3 * DayClock.DAY_TICKS, dayStart);
        CatchUp.runNow(level, List.of(settler));
        helper.assertTrue(held(settler, 0).isEmpty(), "The cake ran out while the player was away: " + held(settler, 0));
        helper.assertTrue(held(settler, 1).get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 7, "Three days of the book: " + held(settler, 1));
        NeedTierGameTests.end(helper, settler, jobBlock);
    }

    /** The corpse keeps the possessions like the rest of the gear; the days the settler is dead do not count. */
    private static void death(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        Settler settler = settler(helper, jobBlock);
        put(settler, 0, Items.CAKE);
        mornings(settler, level, 0, 0);
        BlockPos at = settler.blockPosition();
        settler.kill(level);
        Corpse corpse = level.getEntitiesOfClass(Corpse.class, new AABB(at).inflate(3)).getFirst();
        FallenSettler fallen = corpse.fallen().orElseThrow();
        ItemStack cake = fallen.gear(level).get(Settler.LUXURY_START);
        helper.assertTrue(cake.is(Items.CAKE) && cake.get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 3, "On the corpse: " + cake);
        Settler revived = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        revived.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), fallen.savedSettler()));
        mornings(revived, level, 20, 20);
        helper.assertTrue(revived.getInventory().getItem(Settler.LUXURY_START).get(ModDataComponents.LUXURY_LIFE.get()).daysLeft() == 2,
                "Back after 20 days it loses one: " + revived.getInventory().getItem(Settler.LUXURY_START));
        corpse.discard();
        revived.discard();
        NeedTierGameTests.end(helper, settler, jobBlock);
    }
}
