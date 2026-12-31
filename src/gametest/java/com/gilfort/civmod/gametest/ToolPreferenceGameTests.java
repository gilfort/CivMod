package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.CivMenu;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.job.JobNeeds;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.ToolPreference;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the tool toggle of the Clerk (#563, vault {@code Jobs/Clerk.md}): with "smallest" a settler takes and orders the
 * lowest tier that is enough, with "best" (the default) the highest its skill allows.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ToolPreferenceGameTests {

    /** Skill 45 requires an iron tool (tier 2) and allows diamond. */
    private static final int IRON_SKILL = 45;
    /** Skill 70 requires an enchanted diamond tool (tier 3). */
    private static final int ENCHANTED_SKILL = 70;
    /** Longer than the retry of a blocked job step (600 ticks). */
    private static final int WAIT = 650;
    private static final long WORK_TICKS = 4000L;
    private static final BlockPos MINER = new BlockPos(1, 1, 13);
    private static final BlockPos SECOND_MINER = new BlockPos(1, 1, 17);

    private ToolPreferenceGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "tool_preference_window", ToolPreferenceGameTests::window);
            register(helper, "tool_preference_order", ToolPreferenceGameTests::order);
            register(helper, "tool_preference_next_higher", ToolPreferenceGameTests::nextHigher);
            register(helper, "tool_preference_store", ToolPreferenceGameTests::store);
            register(helper, "tool_preference_collect", ToolPreferenceGameTests::collect);
            register(helper, "tool_preference_dead_end", ToolPreferenceGameTests::deadEnd);
            register(helper, "tool_preference_armor", ToolPreferenceGameTests::armor);
            register(helper, "tool_preference_armor_order", ToolPreferenceGameTests::armorOrder);
            register(helper, "tool_preference_recipe_tool", ToolPreferenceGameTests::recipeTool);
            register(helper, "tool_preference_efficiency_belt", ToolPreferenceGameTests::efficiencyBelt);
            register(helper, "tool_preference_efficiency_store", ToolPreferenceGameTests::efficiencyStore);
            register(helper, "tool_preference_efficiency_guard", ToolPreferenceGameTests::efficiencyGuard);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        TestFunctions.register(helper, name, test);
    }

    // ---------------------------------------------------------------- layout

    private static void smallest(GameTestHelper helper, BlockPos clerk) {
        JobAssignments.setToolPreference(SettlementData.get(helper.getLevel()), clerk, ToolPreference.SMALLEST);
    }

    private static Settler miner(GameTestHelper helper, BlockPos at, int skill, ItemStack belt) {
        return ToolSupplyGameTests.toolWorker(helper, at, ModJobs.MINER.get(), skill, belt);
    }

    private static Container chest(GameTestHelper helper, Settler settler, BlockPos relative) {
        helper.setBlock(relative, Blocks.CHEST);
        helper.assertTrue(JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler),
                helper.absolutePos(relative), false, true) == JobAssignments.PointResult.COLLECT, "The chest is the collect inventory");
        return (Container) helper.getLevel().getBlockEntity(helper.absolutePos(relative));
    }

    private static boolean has(Container container, Item item) {
        return container.hasAnyMatching(stack -> stack.is(item));
    }

    private static boolean onBelt(Settler settler, Item item) {
        for (int i = 0; i < Settler.BELT_SIZE; i++) {
            if (settler.getInventory().getItem(Settler.BELT_START + i).is(item)) {
                return true;
            }
        }
        return false;
    }

    /** The one item the settler has asked the settlement for. */
    private static Item asked(GameTestHelper helper, Settlement settlement, Settler settler) {
        List<Request> open = ToolSupplyGameTests.requestsOf(settlement, settler).stream()
                .filter(request -> request.amount() + request.crafting() > 0).toList();
        helper.assertTrue(open.size() == 1, "One open request: " + settlement.requests());
        return open.getFirst().item().item();
    }

    private static void expect(GameTestHelper helper, Item actual, Item expected, String what) {
        helper.assertTrue(actual == expected, what + ": expected " + expected + ", got " + actual);
    }

    // ---------------------------------------------------------------- the window

    /**
     * The toggle is "best" by default, a member switches it at the Clerk window, the window shows it, it is saved with the block
     * and a JobBlock's tool line names the tier the supply orders.
     */
    private static void window(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = WorkersTabGameTests.clerkBlock(helper);
        BlockPos clerk = helper.absolutePos(WorkersTabGameTests.CLERK);
        Player player = WorkersTabGameTests.player(helper);
        JobBlockMenu menu = WorkersTabGameTests.menu(helper, player);
        SettlementBlock block = settlement.block(clerk).orElseThrow();
        WorkersTab tab = menu.tab(WorkersTab.class).orElseThrow();
        helper.assertTrue(block.toolPreference() == ToolPreference.BEST && WorkersTabGameTests.sees(menu).toolPreference() == ToolPreference.BEST,
                "Best by default");

        helper.assertTrue(menu.clickMenuButton(player, tab.toolButtonId(ToolPreference.SMALLEST)), "The press is taken");
        helper.assertTrue(block.toolPreference() == ToolPreference.SMALLEST, "Switched");
        helper.assertTrue(WorkersTabGameTests.sees(menu).toolPreference() == ToolPreference.SMALLEST, "The window shows it");

        SettlementBlock saved = SettlementBlock.CODEC.parse(JsonOps.INSTANCE,
                SettlementBlock.CODEC.encodeStart(JsonOps.INSTANCE, block).getOrThrow()).getOrThrow();
        helper.assertTrue(saved.toolPreference() == ToolPreference.SMALLEST, "Saved with the block");
        helper.assertTrue(menu.clickMenuButton(player, tab.toolButtonId(ToolPreference.BEST)) && block.toolPreference() == ToolPreference.BEST, "And back");
        helper.succeed();
    }

    // ---------------------------------------------------------------- orders

    /** Nothing is made anywhere: best asks for diamond at skill 45, smallest for iron; at skill 1 smallest asks for wood, not stone. */
    private static void order(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler best = miner(helper, MINER, IRON_SKILL, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, best);
        expect(helper, asked(helper, settlement, best), Items.DIAMOND_PICKAXE, "Best, skill 45");

        smallest(helper, clerk);
        Settler iron = miner(helper, SECOND_MINER, IRON_SKILL, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, iron);
        expect(helper, asked(helper, settlement, iron), Items.IRON_PICKAXE, "Smallest, skill 45");
        Settler wooden = miner(helper, new BlockPos(1, 1, 21), 1, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, wooden);
        expect(helper, asked(helper, settlement, wooden), Items.WOODEN_PICKAXE, "Smallest, skill 1");
        Component line = Component.translatable("civmod.gui.station_types.need.tool", Component.translatable("civmod.gui.station_types.tier.2"));
        helper.assertTrue(JobNeeds.of(helper.getLevel(), ToolSupplyGameTests.jobBlock(iron)).getFirst().tool().text().getString().equals(line.getString()),
                "The tool line names the iron tier: " + JobNeeds.of(helper.getLevel(), ToolSupplyGameTests.jobBlock(iron)).getFirst().tool().text().getString());
        ToolSupplyGameTests.finish(helper, best, iron, wooden);
    }

    /** Only the stone pickaxe can be made: smallest asks for it although wood would be lower. */
    private static void nextHigher(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        SettlementData data = SettlementData.get(helper.getLevel());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos masonry = StonemasonGameTests.masonry(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        Settler mason = ToolSupplyGameTests.worker(helper, data, settlement, masonry, masonry.offset(1, 0, 2), "Steffi", StonemasonGameTests.stonemason());
        helper.assertTrue(Patterns.setOutput(helper.getLevel(), masonry, StonemasonGameTests.stonemason(), 0, ItemKey.of(Items.STONE_PICKAXE)).orElseThrow().checked(), "Pattern checked");
        smallest(helper, clerk);
        Settler miner = miner(helper, MINER, 1, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, miner);
        expect(helper, asked(helper, settlement, miner), Items.STONE_PICKAXE, "The next tier that can be made");
        ToolSupplyGameTests.finish(helper, mason, miner);
    }

    // ---------------------------------------------------------------- the store and the collect inventory

    /** Smallest takes the iron pickaxe from the store, the diamond one only when nothing smaller fits. */
    private static void store(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.DIAMOND_PICKAXE), new ItemStack(Items.IRON_PICKAXE),
                new ItemStack(Items.STONE_PICKAXE)));
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        smallest(helper, clerk);
        Settler first = miner(helper, MINER, IRON_SKILL, ItemStack.EMPTY);
        Container firstChest = chest(helper, first, new BlockPos(3, 1, 13));
        ToolSupplyGameTests.ask(helper, first);
        helper.assertTrue(has(firstChest, Items.IRON_PICKAXE) && !has(firstChest, Items.DIAMOND_PICKAXE), "The iron pickaxe is carried over");
        Settler second = miner(helper, SECOND_MINER, IRON_SKILL, ItemStack.EMPTY);
        Container secondChest = chest(helper, second, new BlockPos(3, 1, 17));
        ToolSupplyGameTests.ask(helper, second);
        helper.assertTrue(has(secondChest, Items.DIAMOND_PICKAXE), "Nothing smaller fits, so the diamond pickaxe goes");
        helper.assertTrue(settlement.requests().isEmpty(), "Nothing is ordered: " + settlement.requests());
        helper.assertTrue(ToolSupplyGameTests.free(level, clerk, Items.STONE_PICKAXE) == 1, "The stone pickaxe does not fit");
        ToolSupplyGameTests.finish(helper, first, second);
    }

    /**
     * From the collect inventory smallest takes the lowest tier that is enough, also the lowest enchanted one. A better tool the
     * settler holds stays with it, and with "Auto supply" off the toggle has no effect.
     */
    private static void collect(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, new BlockPos(8, 0, 20));
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 24; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        SettlementData data = SettlementData.get(level);
        smallest(helper, clerk);

        Settler plain = ToolSupplyGameTests.miner(helper, MINER, IRON_SKILL);
        Container plainChest = chest(helper, plain, new BlockPos(3, 1, 13));
        plainChest.setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
        plainChest.setItem(1, new ItemStack(Items.IRON_PICKAXE));
        Settler enchanted = ToolSupplyGameTests.miner(helper, SECOND_MINER, ENCHANTED_SKILL);
        Container enchantedChest = chest(helper, enchanted, new BlockPos(3, 1, 17));
        enchantedChest.setItem(0, enchantedTool(level, Items.NETHERITE_PICKAXE));
        enchantedChest.setItem(1, enchantedTool(level, Items.DIAMOND_PICKAXE));
        Settler holds = ToolSupplyGameTests.miner(helper, new BlockPos(1, 1, 21), IRON_SKILL);
        holds.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.DIAMOND_PICKAXE));
        Container holdsChest = chest(helper, holds, new BlockPos(3, 1, 21));
        holdsChest.setItem(0, new ItemStack(Items.IRON_PICKAXE));
        for (Settler settler : List.of(plain, enchanted, holds)) {
            settler.setNoAi(false);
            ToolSupplyGameTests.ask(helper, settler);
        }

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(onBelt(plain, Items.IRON_PICKAXE) && onBelt(enchanted, Items.DIAMOND_PICKAXE),
                        "Not fetched yet: " + plain.getInventory().getItem(Settler.BELT_START) + " " + enchanted.getInventory().getItem(Settler.BELT_START)))
                .thenExecute(() -> {
                    helper.assertTrue(has(plainChest, Items.DIAMOND_PICKAXE) && !onBelt(plain, Items.DIAMOND_PICKAXE), "The diamond pickaxe stays");
                    helper.assertTrue(has(enchantedChest, Items.NETHERITE_PICKAXE), "The netherite pickaxe stays");
                    helper.assertTrue(onBelt(holds, Items.DIAMOND_PICKAXE) && !onBelt(holds, Items.IRON_PICKAXE) && has(holdsChest, Items.IRON_PICKAXE),
                            "A better tool that is held stays");
                    JobAssignments.setAutoSupply(data, clerk, false);
                    plain.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_PICKAXE));
                    plain.getInventory().setItem(Settler.BELT_START + 1, ItemStack.EMPTY);
                    plainChest.clearContent();
                    plainChest.setItem(0, new ItemStack(Items.IRON_PICKAXE));
                    plainChest.setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
                })
                .thenIdle(WAIT)
                .thenExecute(() -> ToolSupplyGameTests.ask(helper, plain))
                .thenWaitUntil(() -> helper.assertTrue(onBelt(plain, Items.DIAMOND_PICKAXE), "Best again with the supply off: "
                        + plain.getInventory().getItem(Settler.BELT_START + 1)))
                .thenExecute(() -> {
                    ToolSupplyGameTests.cleanUp(helper, plain, enchanted, holds);
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    private static ItemStack enchantedTool(ServerLevel level, Item item) {
        return enchantedTool(level, item, Enchantments.EFFICIENCY, 1);
    }

    private static ItemStack enchantedTool(ServerLevel level, Item item, ResourceKey<Enchantment> enchantment, int rank) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment), rank);
        return stack;
    }

    private static int efficiency(ServerLevel level, ItemStack stack) {
        return stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY)
                .getLevel(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.EFFICIENCY));
    }

    // ---------------------------------------------------------------- Efficiency

    /** Of two iron pickaxes on the belt the settler works with the higher Efficiency, with the Efficiency one before other enchantments. */
    private static void efficiencyBelt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler miner = miner(helper, MINER, IRON_SKILL, enchantedTool(level, Items.IRON_PICKAXE));
        miner.getInventory().setItem(Settler.BELT_START + 1, enchantedTool(level, Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 3));
        miner.getInventory().setItem(Settler.BELT_START + 2, enchantedTool(level, Items.IRON_PICKAXE, Enchantments.UNBREAKING, 3));
        ItemStack used = miner.getWork().tool(miner.getJobs().getFirst()).orElseThrow();
        helper.assertTrue(efficiency(level, used) == 3, "Efficiency III is used: " + used);
        ToolSupplyGameTests.finish(helper, miner);
    }

    /**
     * From the store and with either toggle the higher Efficiency of one tier goes first; with "smallest" a lower tier still
     * beats a better Efficiency, and a plain tool still beats one with another enchantment.
     */
    private static void efficiencyStore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.IRON_PICKAXE),
                enchantedTool(level, Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 1),
                enchantedTool(level, Items.IRON_PICKAXE, Enchantments.EFFICIENCY, 3),
                enchantedTool(level, Items.IRON_PICKAXE, Enchantments.UNBREAKING, 1),
                enchantedTool(level, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, 5)));
        smallest(helper, clerk);
        List<Settler> miners = new ArrayList<>();
        List<String> taken = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Settler miner = miner(helper, new BlockPos(1, 1, 9 + 4 * i), IRON_SKILL, ItemStack.EMPTY);
            Container chest = chest(helper, miner, new BlockPos(3, 1, 9 + 4 * i));
            ToolSupplyGameTests.ask(helper, miner);
            ItemStack stack = ItemStack.EMPTY;
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                if (!chest.getItem(slot).isEmpty()) {
                    stack = chest.getItem(slot);
                }
            }
            taken.add((stack.is(Items.IRON_PICKAXE) ? "iron" : stack.getItem().toString()) + " " + efficiency(level, stack)
                    + (stack.isEnchanted() ? " enchanted" : ""));
            miners.add(miner);
        }
        List<String> expected = List.of("iron 3 enchanted", "iron 1 enchanted", "iron 0", "iron 0 enchanted");
        helper.assertTrue(taken.equals(expected), "Taken in order " + expected + ", got " + taken);
        ToolSupplyGameTests.finish(helper, miners.toArray(Settler[]::new));
    }

    /** Efficiency means nothing on a weapon: a Guard with "smallest" still takes the plain axe over the Efficiency one. */
    private static void efficiencyGuard(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(enchantedTool(level, Items.IRON_AXE, Enchantments.EFFICIENCY, 5),
                new ItemStack(Items.IRON_AXE)));
        smallest(helper, clerk);
        Settler guard = ToolSupplyGameTests.toolWorker(helper, MINER, ModJobs.GUARD.get(), IRON_SKILL, ItemStack.EMPTY);
        Container chest = chest(helper, guard, new BlockPos(3, 1, 13));
        ToolSupplyGameTests.ask(helper, guard);
        ItemStack taken = ItemStack.EMPTY;
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (!chest.getItem(slot).isEmpty()) {
                taken = chest.getItem(slot);
            }
        }
        helper.assertTrue(taken.is(Items.IRON_AXE) && efficiency(level, taken) == 0, "The plain axe: " + taken);
        ToolSupplyGameTests.finish(helper, guard);
    }

    // ---------------------------------------------------------------- dead ends

    /**
     * The iron pickaxe cannot be made (no ore): smallest steps up to the diamond one; that one cannot be made either, so it goes
     * down to stone and stays below iron from there on.
     */
    private static void deadEnd(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of(new ItemStack(Items.STICK, 4)));
        SettlementData data = SettlementData.get(level);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos smithy = SmithGameTests.smithy(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.SMITHING_TABLE);
        Settler smith = ToolSupplyGameTests.worker(helper, data, settlement, smithy, smithy.offset(1, 0, 2), "Sigrun", SmithGameTests.smith());
        helper.assertTrue(Patterns.setOutput(level, smithy, SmithGameTests.smith(), 0, ItemKey.of(Items.IRON_PICKAXE)).orElseThrow().checked(), "Pattern checked");
        Settler crafter = crafter(helper, data, settlement, Items.DIAMOND_PICKAXE);
        smallest(helper, clerk);
        Settler miner = miner(helper, MINER, IRON_SKILL, ItemStack.EMPTY);
        ToolSupplyGameTests.ask(helper, miner);
        expect(helper, asked(helper, settlement, miner), Items.IRON_PICKAXE, "First");
        UUID iron = ToolSupplyGameTests.requestsOf(settlement, miner).getFirst().id();
        catchUp(level, smith);
        helper.assertTrue(Requests.deadEnd(settlement, iron), "No ingots: " + settlement.requests());

        helper.startSequence().thenIdle(WAIT).thenExecute(() -> {
            ToolSupplyGameTests.ask(helper, miner);
            expect(helper, asked(helper, settlement, miner), Items.DIAMOND_PICKAXE, "One higher");
            catchUp(level, crafter);
        }).thenIdle(WAIT).thenExecute(() -> {
            ToolSupplyGameTests.ask(helper, miner);
            expect(helper, asked(helper, settlement, miner), Items.STONE_PICKAXE, "Below iron");
        }).thenIdle(WAIT).thenExecute(() -> {
            ToolSupplyGameTests.ask(helper, miner);
            expect(helper, asked(helper, settlement, miner), Items.STONE_PICKAXE, "Never back up");
            ToolSupplyGameTests.cleanUp(helper, smith, crafter, miner);
        }).thenSucceed();
    }

    /** A Craftsperson with a checked pattern for the item: it makes the diamond gear a Smith cannot. */
    private static Settler crafter(GameTestHelper helper, SettlementData data, Settlement settlement, Item output) {
        BlockPos workshop = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 9));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 9));
        Settler crafter = ToolSupplyGameTests.worker(helper, data, settlement, workshop, new BlockPos(2, 1, 11), "Carl", CraftspersonGameTests.craftJob());
        CraftspersonGameTests.define(helper, workshop, 0, output);
        return crafter;
    }

    private static void catchUp(ServerLevel level, Settler settler) {
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
    }

    // ---------------------------------------------------------------- the Guard's armor

    /**
     * A Guard of skill 45 takes the iron helmet over the diamond one and keeps what it wears; with "best" it upgrades to diamond.
     */
    private static void armor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        smallest(helper, clerk);
        Settler guard = GuardArmorGameTests.guardAt(helper, MINER, IRON_SKILL);
        Container chest = GuardArmorGameTests.collectChest(helper, guard);
        chest.setItem(0, new ItemStack(Items.DIAMOND_HELMET));
        chest.setItem(1, new ItemStack(Items.IRON_HELMET));
        long day = GuardArmorGameTests.today(level);
        GuardArmorGameTests.check(helper, guard, day);
        helper.assertTrue(GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD).is(Items.IRON_HELMET), "Smallest takes iron: " + GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD));
        GuardArmorGameTests.check(helper, guard, day + 1);
        helper.assertTrue(GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD).is(Items.IRON_HELMET) && has(chest, Items.DIAMOND_HELMET), "It keeps iron");

        JobAssignments.setToolPreference(SettlementData.get(level), clerk, ToolPreference.BEST);
        GuardArmorGameTests.check(helper, guard, day + 2);
        helper.assertTrue(GuardArmorGameTests.worn(guard, EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), "Best upgrades");
        ToolSupplyGameTests.finish(helper, guard);
    }

    /**
     * Only a diamond helmet can be made: smallest orders it, best keeps asking for iron. When the helmet it asked for cannot be
     * made, smallest goes to the next tier that can.
     */
    private static void armorOrder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        SettlementData data = SettlementData.get(level);
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos smithy = SmithGameTests.smithy(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.SMITHING_TABLE);
        Settler smith = ToolSupplyGameTests.worker(helper, data, settlement, smithy, smithy.offset(1, 0, 2), "Sigrun", SmithGameTests.smith());
        Settler crafter = crafter(helper, data, settlement, Items.DIAMOND_HELMET);
        smallest(helper, clerk);
        Settler guard = GuardArmorGameTests.guardAt(helper, MINER, IRON_SKILL);
        long day = GuardArmorGameTests.today(level);
        GuardArmorGameTests.check(helper, guard, day);
        helper.assertTrue(helmet(helper, settlement, guard) == Items.DIAMOND_HELMET, "The next tier that can be made: " + settlement.requests());

        helper.assertTrue(Patterns.setOutput(level, smithy, SmithGameTests.smith(), 0, ItemKey.of(Items.IRON_HELMET)).orElseThrow().checked(), "Pattern checked");
        Settler second = GuardArmorGameTests.guardAt(helper, SECOND_MINER, IRON_SKILL);
        GuardArmorGameTests.check(helper, second, day);
        helper.assertTrue(helmet(helper, settlement, second) == Items.IRON_HELMET, "Iron when it can be made: " + settlement.requests());
        catchUp(level, smith);
        UUID iron = GuardArmorGameTests.armorRequests(settlement, second).stream().filter(request -> request.item().is(Items.IRON_HELMET))
                .findFirst().orElseThrow().id();
        helper.assertTrue(Requests.deadEnd(settlement, iron), "No ingots: " + settlement.requests());
        GuardArmorGameTests.check(helper, second, day + 1);
        helper.assertTrue(helmet(helper, settlement, second) == Items.DIAMOND_HELMET, "One higher after the dead end: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, smith, crafter, guard, second);
    }

    /** The one helmet the Guard has asked for. */
    private static Item helmet(GameTestHelper helper, Settlement settlement, Settler guard) {
        List<Item> helmets = GuardArmorGameTests.armorRequests(settlement, guard).stream().map(request -> request.item().item())
                .filter(item -> new ItemStack(item).is(net.minecraft.tags.ItemTags.HEAD_ARMOR)).toList();
        helper.assertTrue(helmets.size() == 1, "One helmet request: " + settlement.requests());
        return helmets.getFirst();
    }

    // ---------------------------------------------------------------- tools of innate recipes

    /** The Composter takes the wooden hoe from the store, not the iron one. */
    private static void recipeTool(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        FletcherGameTests.Setup setup = FletcherGameTests.setup(helper,
                List.of(new ItemStack(Items.WHEAT, 16), new ItemStack(Items.IRON_HOE), new ItemStack(Items.WOODEN_HOE)),
                List.of(new ItemStack(Items.BONE_MEAL, 2)));
        smallest(helper, setup.clerk());
        BlockPos craft = ComposterGameTests.composting(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.COMPOSTER);
        Settler composter = FletcherGameTests.worker(helper, setup, craft, ComposterGameTests.composter());
        CraftspersonGameTests.catchUp(level, composter, WORK_TICKS);
        helper.assertTrue(composter.getInventory().getItem(Settler.BELT_START).is(Items.WOODEN_HOE),
                "The wooden hoe: " + composter.getInventory().getItem(Settler.BELT_START));
        FletcherGameTests.cleanUp(setup, composter);
        helper.succeed();
    }
}
