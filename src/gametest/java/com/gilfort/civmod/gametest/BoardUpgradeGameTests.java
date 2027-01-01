package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Mission Board upgrades (vault {@code Systems/Mission Jobs.md}): the Nether and End upgrade, the
 * missions behind them and an upgrade a datapack adds ({@code gametest_upgrade}, the Heart of the Sea).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class BoardUpgradeGameTests {

    private static final BlockPos BOARD = new BlockPos(1, 1, 1);
    private static final BlockPos OTHER = new BlockPos(5, 1, 1);
    private static final Identifier ADDON_MISSION = CivMod.id("gametest_upgrade_mission");

    private BoardUpgradeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "board_upgrade_offer", BoardUpgradeGameTests::offer);
            TestFunctions.register(helper, "board_upgrade_use", BoardUpgradeGameTests::use);
            TestFunctions.register(helper, "board_upgrade_break_and_place", BoardUpgradeGameTests::breakAndPlace);
            TestFunctions.register(helper, "board_upgrade_dissolve", BoardUpgradeGameTests::dissolve);
            TestFunctions.register(helper, "board_upgrade_recipe", BoardUpgradeGameTests::recipe);
        });
    }

    /**
     * Nether Fortress (Lv 70), Bastion (Lv 80) and End City (Lv 90) take four days, and a board offers them only from the
     * first refill after it got their upgrade; so does a mission a datapack binds to its own upgrade. An unknown upgrade
     * id does not load.
     */
    private static void offer(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        assertMission(helper, missions, new Expected("nether_fortress", 70, "nether", List.of(BuiltInLootTables.NETHER_BRIDGE)));
        assertMission(helper, missions, new Expected("bastion", 80, "nether", List.of(BuiltInLootTables.BASTION_BRIDGE,
                BuiltInLootTables.BASTION_HOGLIN_STABLE, BuiltInLootTables.BASTION_OTHER, BuiltInLootTables.BASTION_TREASURE)));
        assertMission(helper, missions, new Expected("end_city", 90, "end", List.of(BuiltInLootTables.END_CITY_TREASURE)));

        TestSettlements.setBlock(helper, BOARD, ModBlocks.MISSION_BOARD.get());
        ServerLevel level = helper.getLevel();
        BlockPos board = helper.absolutePos(BOARD);
        SettlementData data = SettlementData.get(level);
        TestAssignments.setStationType(data, board, 0, Items.COMPASS);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        List<Identifier> before = available(data, board, missions);
        helper.assertTrue(before.stream().noneMatch(id -> missions.get(id).upgrade().isPresent()), "No upgrade mission: " + before);

        click(helper, player, BOARD, ModItems.NETHER_UPGRADE.get());
        List<Identifier> nether = available(data, board, missions);
        helper.assertTrue(nether.contains(CivMod.id("nether_fortress")) && nether.contains(CivMod.id("bastion"))
                && !nether.contains(CivMod.id("end_city")) && !nether.contains(ADDON_MISSION), "The Nether missions: " + nether);
        click(helper, player, BOARD, ModItems.END_UPGRADE.get());
        click(helper, player, BOARD, Items.HEART_OF_THE_SEA);
        List<Identifier> all = available(data, board, missions);
        helper.assertTrue(all.contains(CivMod.id("end_city")) && all.contains(ADDON_MISSION), "End and addon missions: " + all);

        Map<Identifier, Mission> behindUpgrade = Map.of(ADDON_MISSION, missions.get(ADDON_MISSION));
        List<MissionOffer.Entry> offered = MissionOffers.refresh(data, board, 7L, behindUpgrade, RandomSource.create(1L));
        helper.assertTrue(offered.size() == 1 && offered.getFirst().mission().equals(ADDON_MISSION), "Offered after the refill: " + offered);
        TestSettlements.setBlock(helper, OTHER, ModBlocks.MISSION_BOARD.get());
        List<MissionOffer.Entry> plain = MissionOffers.refresh(data, helper.absolutePos(OTHER), 7L, behindUpgrade, RandomSource.create(1L));
        helper.assertTrue(plain.isEmpty(), "A board without the upgrade offers none: " + plain);

        JsonObject unknown = JsonParser.parseString("""
                {"title": "Nowhere", "loot_tables": ["minecraft:chests/simple_dungeon"], "days": 1, "recommended_level": 1,
                 "jobs": ["civmod:adventurer"], "upgrade": "civmod:no_such_upgrade"}""").getAsJsonObject();
        helper.assertTrue(Mission.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, level.registryAccess()), unknown).isError(),
                "An unknown upgrade id is an error");
        helper.succeed();
    }

    /**
     * An upgrade is used up once; a second one is refused and kept, as is one used on another JobBlock. The board window
     * shows the installed ones.
     */
    private static void use(GameTestHelper helper) {
        TestSettlements.setBlock(helper, BOARD, ModBlocks.MISSION_BOARD.get());
        TestSettlements.setBlock(helper, OTHER, ModBlocks.MINER_BLOCK.get());
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        JobBlockMenu menu = MissionsTabGameTests.menu(helper);
        helper.assertTrue(MissionsTabGameTests.sees(menu).upgrades().isEmpty(), "A new board has none");

        ItemStack refused = click(helper, player, OTHER, ModItems.NETHER_UPGRADE.get());
        helper.assertTrue(refused.getCount() == 1, "The Miner Block does not take it");
        ItemStack first = click(helper, player, BOARD, ModItems.NETHER_UPGRADE.get());
        helper.assertTrue(first.isEmpty(), "Used up on the Mission Board");
        ItemStack second = click(helper, player, BOARD, ModItems.NETHER_UPGRADE.get());
        helper.assertTrue(second.getCount() == 1, "A second one is refused and kept");
        List<Identifier> shown = MissionsTabGameTests.sees(menu).upgrades();
        helper.assertTrue(shown.equals(List.of(CivMod.id("nether"))), "The window shows it: " + shown);
        helper.succeed();
    }

    /** The dropped Mission Board keeps its upgrades, and the placed one offers their missions again. A new one is plain. */
    private static void breakAndPlace(GameTestHelper helper) {
        TestSettlements.setBlock(helper, BOARD, ModBlocks.MISSION_BOARD.get());
        ServerLevel level = helper.getLevel();
        BlockPos board = helper.absolutePos(BOARD);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);

        helper.assertTrue(drop(level, board).get(ModDataComponents.BOARD_UPGRADES.get()) == null, "Without upgrade the item is plain");
        click(helper, player, BOARD, ModItems.END_UPGRADE.get());
        ItemStack drop = drop(level, board);
        level.destroyBlock(board, false);
        StarterToolGameTests.place(helper, player, drop, BOARD);

        Map<Identifier, Mission> missions = Missions.all(level.registryAccess());
        TestAssignments.setStationType(SettlementData.get(level), board, 0, Items.COMPASS);
        List<Identifier> available = available(SettlementData.get(level), board, missions);
        helper.assertTrue(available.contains(CivMod.id("end_city")), "The placed board has it again: " + available);
        helper.succeed();
    }

    /**
     * A Mission Board and a Clerk JobBlock whose settlement dissolves keep their upgrades and Ledgers when a new Center
     * Block takes them in.
     */
    private static void dissolve(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        BlockPos board = new BlockPos(0, 64, 0);
        BlockPos clerk = board.east(4);
        TestSettlements.place(data, board, ModJobs.ADVENTURER.get(), 1);
        TestSettlements.place(data, clerk, ModJobs.CLERK.get(), 1);
        TestAssignments.setBoardUpgrades(data, board, Set.of(CivMod.id("nether")));
        TestAssignments.setLedgers(data, clerk, 2);
        BlockPos center = data.settlementAt(board).orElseThrow().blocks().stream()
                .filter(SettlementBlock::isCenter).findFirst().orElseThrow().pos();

        SettlementManager.remove(data, center, 0L, SettlementManager.Listener.NONE);
        SettlementManager.morning(data, SettlementRules.CENTERLESS_DAYS + 1, SettlementManager.Listener.NONE);
        helper.assertTrue(data.settlements().isEmpty(), "Dissolved");
        SettlementManager.placeCenter(data, center, ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN, 0L, RandomSource.create(0L),
                SettlementManager.Listener.NONE);

        SettlementBlock adoptedBoard = data.settlementAt(board).flatMap(settlement -> settlement.block(board)).orElseThrow();
        helper.assertTrue(adoptedBoard.boardUpgrades().equals(Set.of(CivMod.id("nether"))), "The upgrade stays: " + adoptedBoard.boardUpgrades());
        SettlementBlock adoptedClerk = data.settlementAt(clerk).flatMap(settlement -> settlement.block(clerk)).orElseThrow();
        helper.assertTrue(adoptedClerk.ledgers() == 2, "The Ledgers stay: " + adoptedClerk.ledgers());
        helper.succeed();
    }

    /** 8 blaze rods or 8 popped chorus fruit around the Scroll of Assignment. */
    private static void recipe(GameTestHelper helper) {
        assertRecipe(helper, Items.BLAZE_ROD, ModItems.NETHER_UPGRADE.get());
        assertRecipe(helper, Items.POPPED_CHORUS_FRUIT, ModItems.END_UPGRADE.get());
        helper.succeed();
    }

    private static void assertRecipe(GameTestHelper helper, Item around, Item result) {
        ServerLevel level = helper.getLevel();
        List<ItemStack> grid = new java.util.ArrayList<>(java.util.Collections.nCopies(9, new ItemStack(around)));
        grid.set(4, new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get()));
        CraftingInput input = CraftingInput.of(3, 3, grid);
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is(result), "Crafts " + result);
    }

    /** What an upgrade mission of the Treasure Hunter is expected to be. */
    private record Expected(String name, int level, String upgrade, List<ResourceKey<LootTable>> loot) {
    }

    private static void assertMission(GameTestHelper helper, Map<Identifier, Mission> missions, Expected expected) {
        String name = expected.name();
        Mission mission = missions.get(CivMod.id(name));
        helper.assertTrue(mission != null, "Mission " + name + " missing: " + missions.keySet());
        helper.assertTrue(mission.jobs().equals(List.of(ModJobs.REGISTRY.getValue(CivMod.id("treasure_hunter")))), name + ": Treasure Hunter only");
        helper.assertTrue(mission.recommendedLevel() == expected.level() && mission.days() == 4 && mission.rolls() == 3,
                name + ": level " + mission.recommendedLevel() + ", days " + mission.days() + ", rolls " + mission.rolls());
        helper.assertTrue(mission.weight() == 10 && mission.maxPerOffer() == 3, name + ": weight " + mission.weight() + ", max " + mission.maxPerOffer());
        helper.assertTrue(mission.lootTables().equals(expected.loot()), name + " loot: " + mission.lootTables());
        helper.assertTrue(mission.upgrade().orElseThrow().is(CivMod.id(expected.upgrade())), name + ": upgrade " + mission.upgrade());
    }

    private static List<Identifier> available(SettlementData data, BlockPos board, Map<Identifier, Mission> missions) {
        return MissionOffers.available(data, board, missions);
    }

    /** Right-clicks the JobBlock with one of the item and returns what is left of the stack. */
    private static ItemStack click(GameTestHelper helper, Player player, BlockPos pos, Item item) {
        ItemStack stack = new ItemStack(item);
        CraftingUpgradeGameTests.click(helper, player, pos, stack);
        return stack;
    }

    private static ItemStack drop(ServerLevel level, BlockPos board) {
        // The loot table result itself; item entities are unreliable in non-ticking test chunks.
        return Block.getDrops(level.getBlockState(board), level, board, level.getBlockEntity(board)).getFirst();
    }
}
