package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.menu.DeadTab;
import com.gilfort.civmod.menu.DeadTabData;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadRecord;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.clock.WorldClocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the "Dead" tab of the Mortuary window (vault {@code Jobs/Undertaker.md}, spec #400, ticket #403): the rows
 * the server reads from the record of the dead, the days left from the window rules, the window that only holds what
 * changed, and the packet codec.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class DeadTabGameTests {

    private static final BlockPos MORTUARY = new BlockPos(1, 1, 1);
    private static final int MORNING_TICKS = 2000;
    private static final long TODAY = 20L;

    private DeadTabGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "dead_tab_lists_running_windows_oldest_first", DeadTabGameTests::listsRunningWindowsOldestFirst);
            register(helper, "dead_tab_days_left_follow_the_window", DeadTabGameTests::daysLeftFollowTheWindow);
            register(helper, "dead_tab_is_empty_without_a_mortuary", DeadTabGameTests::emptyWithoutAMortuary);
            register(helper, "dead_tab_window_keeps_what_the_server_read", DeadTabGameTests::windowKeepsWhatTheServerRead);
            register(helper, "dead_tab_packet_round_trip", DeadTabGameTests::packetRoundTrip);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static Settlement mortuary(GameTestHelper helper) {
        TestSettlements.setBlock(helper, MORTUARY, ModBlocks.MORTUARY.get());
        return JobBlockSite.at(helper.getLevel(), helper.absolutePos(MORTUARY)).orElseThrow().settlement();
    }

    private static DeadEntry dead(String name, BlockPos pos, DeadState state, long deathDay) {
        return new DeadEntry(UUID.randomUUID(), Component.literal(name), pos, state, deathDay, deathDay + 8, Optional.empty(), Optional.empty());
    }

    private static void record(ServerLevel level, Settlement settlement, DeadEntry... entries) {
        SettlementData.get(level).updateDead(settlement, old -> {
            DeadRecord changed = DeadRecord.NONE;
            for (DeadEntry entry : entries) {
                changed = changed.with(entry);
            }
            return changed;
        });
    }

    private static void setDay(ServerLevel level, long day) {
        level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD),
                day * DayClock.DAY_TICKS + MORNING_TICKS);
    }

    private static List<String> names(DeadTabData tab) {
        return tab.dead().stream().map(row -> row.name().getString()).toList();
    }

    private static List<Integer> daysLeft(DeadTabData tab) {
        return tab.dead().stream().map(DeadTabData.Row::daysLeft).toList();
    }

    private static void cleanUp(ServerLevel level, Settlement settlement) {
        record(level, settlement);
        CorpseRules.use(CorpseRules.FALLBACK);
    }

    // ---------------------------------------------------------------- tests

    /**
     * Name, place and days left of every dead settler whose window runs; the oldest death first whatever order the record
     * was filled in; a window that is over is left out.
     */
    private static void listsRunningWindowsOldestFirst(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = mortuary(helper);
        CorpseRules.use(CorpseRules.FALLBACK);
        setDay(level, TODAY);
        BlockPos annaAt = helper.absolutePos(new BlockPos(3, 1, 3));
        BlockPos bertAt = helper.absolutePos(new BlockPos(5, 1, 5));
        BlockPos coraAt = helper.absolutePos(new BlockPos(7, 1, 7));
        // Day of death 20 with 7 window days ends on day 28; 15 ends on 23; 19 on 27; 12 on 20, which is today.
        record(level, settlement, dead("Anna", annaAt, DeadState.CORPSE, 20L), dead("Bert", bertAt, DeadState.GRAVE, 15L),
                dead("Cora", coraAt, DeadState.CARRIED, 19L), dead("Dora", helper.absolutePos(new BlockPos(9, 1, 9)), DeadState.GRAVE, 12L));

        DeadTabData tab = DeadTabData.of(level, helper.absolutePos(MORTUARY));

        helper.assertValueEqual(names(tab), List.of("Bert", "Cora", "Anna"), "Oldest death first, the ended window left out");
        helper.assertValueEqual(daysLeft(tab), List.of(3, 7, 8), "Days left count down to the end day");
        helper.assertValueEqual(tab.dead().stream().map(DeadTabData.Row::state).toList(), List.of(DeadState.GRAVE, DeadState.CARRIED, DeadState.CORPSE),
                "Corpse, carried or grave");
        helper.assertValueEqual(tab.dead().stream().map(DeadTabData.Row::pos).toList(), List.of(bertAt, coraAt, annaAt), "The place of each");

        cleanUp(level, settlement);
        helper.succeed();
    }

    /**
     * The days left come from the window rules and the clock now, not from the end day saved in the entry: a shorter window
     * and a later day both count down, and a window that ends leaves the list.
     */
    private static void daysLeftFollowTheWindow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = mortuary(helper);
        BlockPos mortuary = helper.absolutePos(MORTUARY);
        record(level, settlement, dead("Anna", mortuary, DeadState.CORPSE, TODAY), dead("Bert", mortuary, DeadState.GRAVE, 15L));

        CorpseRules.use(new CorpseRules(2));
        setDay(level, TODAY);
        DeadTabData first = DeadTabData.of(level, mortuary);
        helper.assertValueEqual(names(first), List.of("Anna"), "A window of 2 days has ended for the death on day 15");
        helper.assertValueEqual(daysLeft(first), List.of(3), "Day of death + 2 days + 1 = day 23, so 3 days left on day 20");

        setDay(level, TODAY + 2);
        helper.assertValueEqual(daysLeft(DeadTabData.of(level, mortuary)), List.of(1), "The last day reads 1");

        setDay(level, TODAY + 3);
        helper.assertTrue(DeadTabData.of(level, mortuary).dead().isEmpty(), "The morning of the end day empties the list");

        cleanUp(level, settlement);
        helper.succeed();
    }

    /** Any other position reads as an empty tab, also a JobBlock that is not the Mortuary. */
    private static void emptyWithoutAMortuary(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = mortuary(helper);
        setDay(level, TODAY);
        record(level, settlement, dead("Anna", helper.absolutePos(MORTUARY), DeadState.CORPSE, TODAY));
        TestSettlements.setBlock(helper, new BlockPos(3, 1, 1), ModBlocks.GUARD_POST.get());

        helper.assertTrue(DeadTabData.of(level, helper.absolutePos(new BlockPos(3, 1, 1))).equals(DeadTabData.EMPTY), "A Guard Post has no dead");
        helper.assertTrue(DeadTabData.of(level, helper.absolutePos(new BlockPos(6, 1, 6))).equals(DeadTabData.EMPTY), "Nothing at the position");

        cleanUp(level, settlement);
        helper.succeed();
    }

    /**
     * The window of the player holds the rows once the server read them, and reads equal rows as equal, so an unchanged
     * record sends nothing again ({@code TabData#sync}); a changed record changes the value. Nothing reads while no window is
     * open: the read lives in {@link JobBlockMenu#broadcastChanges()} of an open window.
     */
    private static void windowKeepsWhatTheServerRead(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = mortuary(helper);
        CorpseRules.use(CorpseRules.FALLBACK);
        setDay(level, TODAY);
        BlockPos mortuary = helper.absolutePos(MORTUARY);
        record(level, settlement, dead("Anna", mortuary, DeadState.CORPSE, TODAY));

        Player player = helper.makeMockPlayer(GameType.CREATIVE);
        JobBlockEntity entity = (JobBlockEntity) level.getBlockEntity(mortuary);
        JobBlockMenu menu = new JobBlockMenu(1, player.getInventory(), entity, JobBlockInfo.of(ModJobs.UNDERTAKER.get(), 1));
        DeadTab tab = menu.tab(DeadTab.class).orElseThrow();
        helper.assertTrue(tab.data().get().dead().isEmpty(), "Nothing before the first read");
        helper.assertTrue(menu.tabs().contains(tab) && tab.synced().isPresent(), "The tab is synced while the window is open");

        menu.resend();
        helper.assertValueEqual(names(tab.data().get()), List.of("Anna"), "The window holds the row read");
        helper.assertTrue(tab.data().get().equals(DeadTabData.of(level, mortuary)), "An unchanged record reads equal, so nothing is sent again");

        record(level, settlement, dead("Anna", mortuary, DeadState.CORPSE, TODAY), dead("Bert", mortuary, DeadState.GRAVE, 18L));
        helper.assertValueEqual(names(tab.data().get()), List.of("Anna"), "The window keeps the old value until the next read");
        menu.resend();
        helper.assertValueEqual(names(tab.data().get()), List.of("Bert", "Anna"), "The next read picks up the change");

        cleanUp(level, settlement);
        helper.succeed();
    }

    /** The rows survive the packet codec: names are text components, places block positions, states and days whole numbers. */
    private static void packetRoundTrip(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        DeadTabData sent = new DeadTabData(List.of(
                new DeadTabData.Row(Component.translatable("civmod.test.name"), new BlockPos(3, 64, -7), DeadState.CORPSE, 8),
                new DeadTabData.Row(Component.literal("Bert"), new BlockPos(-20, 70, 15), DeadState.CARRIED, 1),
                new DeadTabData.Row(Component.literal("Cora"), new BlockPos(8, 65, 9), DeadState.GRAVE, 300)));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());

        DeadTabData.Sync.STREAM_CODEC.encode(buffer, new DeadTabData.Sync(7, sent));
        DeadTabData.Sync received = DeadTabData.Sync.STREAM_CODEC.decode(buffer);

        helper.assertValueEqual(received.containerId(), 7, "The window it belongs to");
        helper.assertTrue(received.tab().equals(sent), "The rows arrive as they were sent: " + received.tab());
        helper.succeed();
    }
}
