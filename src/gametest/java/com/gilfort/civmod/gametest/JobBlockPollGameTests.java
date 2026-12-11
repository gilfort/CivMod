package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.StockRule;
import com.gilfort.civmod.menu.CivMenu;
import com.gilfort.civmod.menu.ClerkTabData;
import com.gilfort.civmod.menu.DeliveryOrdersTab;
import com.gilfort.civmod.menu.FuelTab;
import com.gilfort.civmod.menu.FuelTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.menu.JobBlockTab;
import com.gilfort.civmod.menu.PatternsTab;
import com.gilfort.civmod.menu.PatternsTabData;
import com.gilfort.civmod.menu.StationTypesTab;
import com.gilfort.civmod.menu.StationTypesTabData;
import com.gilfort.civmod.menu.StorageTab;
import com.gilfort.civmod.menu.TasksTab;
import com.gilfort.civmod.menu.WorkersTab;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Fuels;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.StockRules;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the sync of an open JobBlock window (#475, vault {@code Systems/JobBlock.md}): the once-a-second poll
 * reads what the player sees with the selected tab, an edit reads every tab.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class JobBlockPollGameTests {

    private static final BlockPos BLOCK = new BlockPos(1, 1, 1);
    /** More broadcasts than the poll interval, so at least one poll runs. */
    private static final int ONE_POLL = 25;

    private JobBlockPollGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "job_block_tabs_poll_leaves_hidden_tabs", JobBlockPollGameTests::pollLeavesHiddenTabs);
            register(helper, "job_block_tabs_poll_edit_reads_every_tab", JobBlockPollGameTests::editReadsEveryTab);
            register(helper, "job_block_tabs_poll_clerk_workers_line", JobBlockPollGameTests::pollReadsClerkDataForWorkersTab);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A player at the JobBlock whose window may send it payloads. */
    private static ServerPlayer player(GameTestHelper helper) {
        return TestPlayers.addDeaf(helper, helper.absoluteVec(Vec3.atCenterOf(BLOCK).add(0, 1, 1)));
    }

    /** The window of the JobBlock as the server opens it: its first broadcast has read the tabs. */
    private static JobBlockMenu open(GameTestHelper helper, ServerPlayer player) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(BLOCK);
        JobBlockEntity entity = (JobBlockEntity) level.getBlockEntity(pos);
        SettlementBlock block = JobBlockSite.blockAt(level, pos).orElseThrow();
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), entity, JobBlockInfo.of(block.jobType(), block.level()));
        menu.broadcastChanges();
        return menu;
    }

    /** The player clicks a tab: the server selects it and broadcasts, as for every menu button. */
    private static void select(JobBlockMenu menu, ServerPlayer player, Class<? extends JobBlockTab> tab) {
        menu.clickMenuButton(player, CivMenu.tabButtonId(menu.tab(tab).orElseThrow().index()));
        menu.broadcastChanges();
    }

    private static void poll(JobBlockMenu menu) {
        for (int i = 0; i < ONE_POLL; i++) {
            menu.broadcastChanges();
        }
    }

    private static FuelTabData fuel(JobBlockMenu menu) {
        return menu.tab(FuelTab.class).orElseThrow().data().get();
    }

    private static ClerkTabData clerk(JobBlockMenu menu) {
        return menu.tab(TasksTab.class).orElseThrow().data().get();
    }

    private static StationTypesTabData stationTypes(JobBlockMenu menu) {
        return menu.tab(StationTypesTab.class).orElseThrow().data().get();
    }

    // ---------------------------------------------------------------- tests

    /**
     * With the Storage tab open the poll keeps the header (Workers) and the tab bar (Station Types) current and leaves the
     * Fuel tab alone; opening the Fuel tab reads it at once.
     */
    private static void pollLeavesHiddenTabs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, BLOCK, ModBlocks.SMELTER_BLOCK.get());
        BlockPos pos = helper.absolutePos(BLOCK);
        ServerPlayer player = player(helper);
        JobBlockMenu menu = open(helper, player);
        FuelTabData first = fuel(menu);
        helper.assertTrue(first.equals(FuelTabData.of(level, pos)) && !first.fuel().isEmpty(), "A new window reads every tab: " + first);
        select(menu, player, StorageTab.class);

        helper.assertTrue(Fuels.clear(level, pos, 0), "A fuel removed");
        SettlementManager.setLevel(SettlementData.get(level), pos, 2, SettlementManager.Listener.NONE);
        JobAssignments.setDelivery(SettlementData.get(level), pos, true);
        poll(menu);

        helper.assertTrue(menu.workers().byDeliveryman(), "Header data: the Workers data is current");
        helper.assertValueEqual(stationTypes(menu).open(), 2, "Tab bar data: open Station Types slots");
        helper.assertValueEqual(fuel(menu), first, "The hidden Fuel tab is not read");

        select(menu, player, FuelTab.class);
        helper.assertValueEqual(fuel(menu), FuelTabData.of(level, pos), "The opened tab is read at once");
        TestPlayers.remove(player);
        helper.succeed();
    }

    /**
     * An edit reads the hidden tabs too: a button at once, a pattern edit (here from the Storage tab, as a recipe
     * viewer's transfer sends it) with the next broadcast, also when a tab click comes in before that broadcast.
     */
    private static void editReadsEveryTab(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, BLOCK, ModBlocks.SMELTER_BLOCK.get());
        BlockPos pos = helper.absolutePos(BLOCK);
        ServerPlayer player = player(helper);
        JobBlockMenu menu = open(helper, player);
        select(menu, player, StorageTab.class);
        PatternsTab patterns = PatternsTab.of(menu, ModJobs.SMELTER.get()).orElseThrow();

        helper.assertTrue(Fuels.set(level, pos, 0, Items.COAL_BLOCK), "A fuel changed");
        menu.clickMenuButton(player, patterns.deliveryButtonId(true));
        helper.assertValueEqual(fuel(menu), FuelTabData.of(level, pos), "A button re-sends the hidden Fuel tab at once");

        helper.assertTrue(Fuels.clear(level, pos, 0), "A fuel removed");
        patterns.edit(PatternsTabData.Edit.clear(menu.containerId, patterns.job(), 0));
        select(menu, player, WorkersTab.class);
        helper.assertValueEqual(fuel(menu), FuelTabData.of(level, pos), "A pattern edit re-sends the hidden Fuel tab");
        TestPlayers.remove(player);
        helper.succeed();
    }

    /**
     * The Clerk's Workers tab shows a Warehouse line from the data of the Stock and Tasks tabs, so the poll reads that
     * data there too, but not with the Delivery Orders tab open.
     */
    private static void pollReadsClerkDataForWorkersTab(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, BLOCK, ModBlocks.CLERK_BLOCK.get());
        BlockPos pos = helper.absolutePos(BLOCK);
        ServerPlayer player = player(helper);
        JobBlockMenu menu = open(helper, player);

        helper.assertTrue(StockRules.setRule(SettlementData.get(level), pos, StockRule.minimum(0, ItemKey.of(Items.TORCH), 4, 0)), "A rule");
        poll(menu);
        helper.assertValueEqual(clerk(menu), ClerkTabData.of(level, pos), "Read with the Workers tab open");

        select(menu, player, DeliveryOrdersTab.class);
        ClerkTabData before = clerk(menu);
        helper.assertTrue(StockRules.setRule(SettlementData.get(level), pos, StockRule.minimum(1, ItemKey.of(Items.STICK), 4, 0)), "Another rule");
        poll(menu);
        helper.assertValueEqual(clerk(menu), before, "Not read with the Delivery Orders tab open");

        select(menu, player, TasksTab.class);
        helper.assertValueEqual(clerk(menu), ClerkTabData.of(level, pos), "The Tasks tab shares it and reads it at once");
        TestPlayers.remove(player);
        helper.succeed();
    }
}
