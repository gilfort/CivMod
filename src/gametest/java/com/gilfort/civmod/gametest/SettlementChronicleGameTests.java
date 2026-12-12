package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.LongStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.menu.AdministratorMenu;
import com.gilfort.civmod.menu.ChronicleTabData;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementChronicle;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import io.netty.buffer.Unpooled;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Settlement Chronicle (vault {@code Systems/Chronicle.md}) and the Administrator window it is read in.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlementChronicleGameTests {

    private static final BlockPos ANCHOR = new BlockPos(2, 1, 2);
    private static final Vec3 SETTLER_AT = new Vec3(2.5, 1.0, 2.5);
    /** A line type an addon would register. */
    private static final Identifier TEST_TYPE = CivMod.id("test_line");

    private SettlementChronicleGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settlement_chronicle_founding", SettlementChronicleGameTests::founding);
            register(helper, "settlement_chronicle_founder_named", SettlementChronicleGameTests::founderNamed);
            register(helper, "settlement_chronicle_days", SettlementChronicleGameTests::days);
            register(helper, "settlement_chronicle_addon_api", SettlementChronicleGameTests::addonApi);
            register(helper, "settlement_chronicle_dissolve", SettlementChronicleGameTests::dissolve);
            register(helper, "settlement_chronicle_window_button", SettlementChronicleGameTests::windowButton);
            register(helper, "settlement_chronicle_window_closes", SettlementChronicleGameTests::windowCloses);
            register(helper, "settlement_chronicle_pages", SettlementChronicleGameTests::pages);
        });
        event.register(CivModApi.SETTLEMENT_ENTRY_TYPE_REGISTRY,
                helper -> helper.register(TEST_TYPE, SettlementEntryType.of("settlement_chronicle.test.line")));
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement founded without a player, in data of its own. */
    private static Settlement standalone(GameTestHelper helper, SettlementData data) {
        return SettlementManager.placeCenter(data, helper.absolutePos(ANCHOR), ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN,
                helper.getLevel().getGameTime(), RandomSource.create(0L), SettlementManager.Listener.NONE).settlement().orElseThrow();
    }

    private static SettlementData savedAndLoaded(GameTestHelper helper, SettlementData data) {
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        return SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
    }

    private static SettlementEntry entry(String type, List<String> params, long day) {
        return new SettlementEntry(CivMod.id(type), params, day);
    }

    private static SettlementEntryType testType() {
        return ModSettlementEntryTypes.REGISTRY.getOptional(TEST_TYPE).orElseThrow();
    }

    /** A hand-built Human settler that does not think and belongs to no settlement. */
    private static Settler handBuilt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = helper.absoluteVec(SETTLER_AT);
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        return settler;
    }

    // ---------------------------------------------------------------- the founding

    /**
     * Every founding writes its line, on Day 1, also without a player. The line stays when the founding day is filled in
     * afterwards and through a save.
     */
    private static void founding(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        List<SettlementEntry> expected = List.of(entry("founding", List.of(), 1));
        helper.assertTrue(settlement.chronicle().equals(expected), "The founding line: " + settlement.chronicle());

        data.foundingDay(settlement, DayClock.day(helper.getLevel()));
        helper.assertTrue(settlement.chronicle().equals(expected), "Still there with the founding day: " + settlement.chronicle());
        List<SettlementEntry> loaded = savedAndLoaded(helper, data).settlement(settlement.id()).orElseThrow().chronicle();
        helper.assertTrue(loaded.equals(expected), "Saved: " + loaded);
        for (List<String> params : List.of(List.<String>of(), List.of("Alex"))) {
            Component text = ModSettlementEntryTypes.FOUNDING.get().text().apply(params);
            helper.assertTrue(text.getContents() instanceof TranslatableContents translatable
                    && Language.getInstance().has(translatable.getKey()), "A text of its own: " + text);
        }
        helper.succeed();
    }

    /** The line of a settlement that a player founded names the player. */
    private static void founderNamed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(ANCHOR);
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(center.north(2)));
        try {
            level.setBlock(center, ModBlocks.HUMAN_CENTER_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
            SettlementWorld.placedByPlayer(level, center, player, 1);
            Settlement settlement = SettlementData.get(level).settlementAt(center)
                    .orElseThrow(() -> helper.assertionException("No settlement founded"));
            List<SettlementEntry> expected = List.of(entry("founding", List.of(player.getName().getString()), 1));
            helper.assertTrue(settlement.chronicle().equals(expected), "The founding line: " + settlement.chronicle());
            Optional<Long> founding = settlement.foundingDay();
            helper.assertTrue(founding.equals(Optional.of(DayClock.day(level))), "The founding day: " + founding);
            helper.succeed();
        } finally {
            TestPlayers.remove(player);
        }
    }

    // ---------------------------------------------------------------- the lines

    /**
     * A line is dated with the day of its event, counted from the founding, and listed by that day: one worked out late, as in
     * catch-up, goes before the lines of later days. Lines of one day keep the order they were written in.
     */
    private static void days(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        data.foundingDay(settlement, 100L);

        SettlementChronicle.write(data, settlement, testType(), List.of("first"), 104L);
        SettlementChronicle.write(data, settlement, testType(), List.of("late"), 102L);
        SettlementChronicle.write(data, settlement, testType(), List.of("second"), 104L);

        List<SettlementEntry> expected = List.of(entry("founding", List.of(), 1), entry("test_line", List.of("late"), 3),
                entry("test_line", List.of("first"), 5), entry("test_line", List.of("second"), 5));
        helper.assertTrue(settlement.chronicle().equals(expected), "Lines by day: " + settlement.chronicle());
        helper.succeed();
    }

    /** An addon writes a line for the settlement of a loaded settler, dated with the settlement day of now. */
    private static void addonApi(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        TestSettlements.foundedOn(settlement, DayClock.day(level) - 4);
        Settler settler = handBuilt(helper);
        try {
            helper.assertFalse(CivModApi.addSettlementEntry(settler, ModSettlementEntryTypes.FOUNDING, List.of()),
                    "A settler without a settlement writes nothing");
            settler.joinSettlement(SettlementData.get(level), settlement);

            helper.assertTrue(CivModApi.addSettlementEntry(settler, () -> testType(), List.of("pike")), "The line is written");

            List<SettlementEntry> expected = List.of(entry("test_line", List.of("pike"), 5));
            helper.assertTrue(settlement.chronicle().equals(expected), "The line: " + settlement.chronicle());
            helper.assertFalse(CivModApi.addSettlementEntry(new ItemEntity(level, 0, 0, 0, new ItemStack(Items.STICK)), () -> testType(),
                    List.of()), "An item has no settlement");
            helper.succeed();
        } finally {
            settler.discard();
        }
    }

    /** The chronicle stays while a settlement has no Center Block and goes when it dissolves. */
    private static void dissolve(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        List<SettlementEntry> expected = List.copyOf(settlement.chronicle());
        long today = DayClock.day(helper.getLevel());

        SettlementManager.remove(data, helper.absolutePos(ANCHOR), today, SettlementManager.Listener.NONE);
        helper.assertTrue(settlement.centerGrace().isPresent(), "In its grace days");
        List<SettlementEntry> inGrace = savedAndLoaded(helper, data).settlement(settlement.id()).orElseThrow().chronicle();
        helper.assertTrue(!expected.isEmpty() && inGrace.equals(expected), "Kept during the grace days: " + inGrace);

        SettlementManager.morning(data, today + SettlementRules.CENTERLESS_DAYS + 1, SettlementManager.Listener.NONE);
        helper.assertTrue(data.settlement(settlement.id()).isEmpty() && savedAndLoaded(helper, data).settlement(settlement.id()).isEmpty(),
                "Dissolved, and its chronicle with it");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the window

    /** A settlement of the level and one of its settlers, with a player next to it. */
    private record Office(Settlement settlement, Settler settler, ServerPlayer player, BlockPos desk) {

        static Office of(GameTestHelper helper) {
            Settlement settlement = VillagerConversionGameTests.settlement(helper);
            Settler settler = handBuilt(helper);
            settler.joinSettlement(SettlementData.get(helper.getLevel()), settlement);
            ServerPlayer player = TestPlayers.addDeaf(helper, helper.absoluteVec(SETTLER_AT));
            return new Office(settlement, settler, player, helper.absolutePos(ANCHOR));
        }

        void appoint() {
            settler.addJob(new SettlerJob(ModJobs.ADMINISTRATOR.get(), desk));
        }

        /** Clicks the button of the settler window that leads to the Administrator window. */
        void clickButton() {
            SettlerMenu menu = new SettlerMenu(1, player.getInventory(), settler, SettlerInfo.of(settler));
            player.containerMenu = menu;
            menu.clickMenuButton(player, SettlerMenu.BUTTON_ADMINISTRATOR);
        }

        AdministratorMenu window(GameTestHelper helper) {
            helper.assertTrue(AdministratorMenu.open(player, settler, Optional.empty()), "The window opens");
            return (AdministratorMenu) player.containerMenu;
        }

        void leave() {
            TestPlayers.remove(player);
            settler.discard();
        }
    }

    /** Only a settler that holds the Administrator job leads to the window. */
    private static void windowButton(GameTestHelper helper) {
        Office office = Office.of(helper);
        try {
            office.clickButton();
            helper.assertTrue(office.player().containerMenu instanceof SettlerMenu, "No window without the job");
            helper.assertFalse(AdministratorMenu.open(office.player(), office.settler(), Optional.empty()), "Nor opened directly");

            office.appoint();
            office.clickButton();

            helper.assertTrue(office.player().containerMenu instanceof AdministratorMenu, "The window: " + office.player().containerMenu);
            AdministratorMenu menu = (AdministratorMenu) office.player().containerMenu;
            helper.assertTrue(menu.getTabCount() == 3 && menu.getActiveTab() == AdministratorMenu.TAB_CHRONICLE,
                    "Three tabs, the Chronicle first");
            helper.assertTrue(menu.stillValid(office.player()), "And stays open");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    /**
     * The window closes when its settler loses the job or dies, and when the player walks away. Opened from the Center Block's
     * Workers tab, it also stays open there.
     */
    private static void windowCloses(GameTestHelper helper) {
        Office office = Office.of(helper);
        try {
            office.appoint();
            AdministratorMenu menu = office.window(helper);
            office.settler().removeJob(office.desk());
            helper.assertFalse(menu.stillValid(office.player()), "The job is gone");
            helper.assertTrue(menu.chroniclePage(office.player(), ChronicleTabData.NEWEST).isEmpty(), "Nothing more is read");

            office.appoint();
            helper.assertTrue(menu.stillValid(office.player()), "The job again");
            office.player().snapTo(office.player().position().add(0.0, 20.0, 0.0));
            helper.assertFalse(menu.stillValid(office.player()), "Out of reach");
            helper.assertTrue(AdministratorMenu.open(office.player(), office.settler(), Optional.of(office.desk())), "Opened at the block");
            AdministratorMenu atBlock = (AdministratorMenu) office.player().containerMenu;
            office.player().snapTo(Vec3.atCenterOf(office.desk().above()));
            office.settler().snapTo(office.settler().position().add(0.0, 30.0, 0.0));
            helper.assertTrue(atBlock.stillValid(office.player()), "At the block the settler works at");

            office.settler().kill(helper.getLevel());
            helper.assertFalse(atBlock.stillValid(office.player()), "The settler is dead");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    /**
     * The newest 20 lines come first and each further page holds the 20 before them, down to the first line. Lines written in
     * the meantime do not shift the pages; they show when the newest are asked for again.
     */
    private static void pages(GameTestHelper helper) {
        Office office = Office.of(helper);
        try {
            office.appoint();
            SettlementData data = SettlementData.get(helper.getLevel());
            // Founded on clock day 1, so a line of clock day N reads Day N.
            TestSettlements.foundedOn(office.settlement(), 1L);
            int before = office.settlement().chronicle().size();
            for (int i = before + 1; i <= 45; i++) {
                SettlementChronicle.write(data, office.settlement(), testType(), List.of(Integer.toString(i)), i);
            }
            AdministratorMenu menu = office.window(helper);
            RegistryFriendlyByteBuf access = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(),
                    ConnectionType.NEOFORGE);
            WindowAccess.STREAM_CODEC.encode(access, menu.access());
            AdministratorMenu client = new AdministratorMenu(menu.containerId, office.player().getInventory(), access);

            ChronicleTabData.Page first = menu.chroniclePage(office.player(), ChronicleTabData.NEWEST).orElseThrow();
            helper.assertTrue(days(first).equals(range(45, 26)), "The newest 20, newest first: " + days(first));
            SettlementChronicle.write(data, office.settlement(), testType(), List.of("new"), 46L);
            ChronicleTabData.Page second = menu.chroniclePage(office.player(), first.older()).orElseThrow();
            helper.assertTrue(days(second).equals(range(25, 6)), "The 20 before them: " + days(second));
            ChronicleTabData.Page third = menu.chroniclePage(office.player(), second.older()).orElseThrow();
            helper.assertTrue(days(third).equals(range(5, before + 1)) && third.older() == 0, "The rest: " + days(third));

            helper.assertTrue(received(helper, first).applyTo(client) && received(helper, second).applyTo(client), "The client takes them");
            helper.assertFalse(second.applyTo(client), "A page that came twice is dropped");
            helper.assertTrue(third.applyTo(client), "And the last");
            List<Long> shown = client.chronicle().lines().stream().map(SettlementEntry::day).toList();
            helper.assertTrue(shown.equals(range(45, before + 1)) && client.chronicle().older() == 0, "All of them in order: " + shown);

            ChronicleTabData.Page again = menu.chroniclePage(office.player(), ChronicleTabData.NEWEST).orElseThrow();
            helper.assertTrue(days(again).equals(range(46, 27)), "The new line shows now: " + days(again));
            helper.assertTrue(again.applyTo(client) && client.chronicle().lines().equals(again.entries()), "And starts over");
            helper.succeed();
        } finally {
            office.leave();
        }
    }

    private static List<Long> days(ChronicleTabData.Page page) {
        return page.entries().stream().map(SettlementEntry::day).toList();
    }

    /** The days from {@code newest} down to {@code oldest}. */
    private static List<Long> range(long newest, long oldest) {
        return LongStream.rangeClosed(oldest, newest).map(day -> newest + oldest - day).boxed().toList();
    }

    /** A page as it arrives on the client. */
    private static ChronicleTabData.Page received(GameTestHelper helper, ChronicleTabData.Page page) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess(),
                ConnectionType.NEOFORGE);
        ChronicleTabData.Page.STREAM_CODEC.encode(buffer, page);
        return ChronicleTabData.Page.STREAM_CODEC.decode(buffer);
    }
}
