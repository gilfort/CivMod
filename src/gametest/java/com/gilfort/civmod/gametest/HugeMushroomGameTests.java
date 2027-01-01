package com.gilfort.civmod.gametest;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.JobBuffer;
import com.gilfort.civmod.job.LumberjackOutput;
import com.gilfort.civmod.job.WoodScan;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for huge mushrooms and huge fungi as the Lumberjack's trees (#581). */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HugeMushroomGameTests {

    private static final Identifier BROWN_MUSHROOM = Identifier.withDefaultNamespace("brown_mushroom");
    private static final Identifier RED_MUSHROOM = Identifier.withDefaultNamespace("red_mushroom");
    private static final int SAMPLES = 20000;

    private HugeMushroomGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "lumberjack_huge_mushroom_scan", HugeMushroomGameTests::scan);
            register(helper, "lumberjack_huge_mushroom_works_in_world", HugeMushroomGameTests::worksInWorld);
            register(helper, "lumberjack_huge_fungus_rare_yield", HugeMushroomGameTests::fungusRareYield);
            register(helper, "lumberjack_huge_mushroom_silk_touch", HugeMushroomGameTests::mushroomSilkTouch);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A column of stems with a flat 3×3 cap on top. */
    private static void mushroom(GameTestHelper helper, int x, int z, int stems, Block stem, Block cap) {
        for (int y = 1; y <= stems; y++) {
            helper.setBlock(new BlockPos(x, y, z), stem);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                helper.setBlock(new BlockPos(x + dx, stems + 1, z + dz), cap);
            }
        }
    }

    private static WoodScan.Result scanOf(GameTestHelper helper) {
        return new WoodScan(helper.absolutePos(new BlockPos(3, 2, 3)), 10).runAll(helper.getLevel());
    }

    /** Stems count like logs, split into brown and red mushrooms by the cap blocks found; caps alone are no trees. */
    private static void scan(GameTestHelper helper) {
        mushroom(helper, 1, 1, 6, Blocks.MUSHROOM_STEM, Blocks.BROWN_MUSHROOM_BLOCK);
        mushroom(helper, 5, 1, 3, Blocks.MUSHROOM_STEM, Blocks.RED_MUSHROOM_BLOCK);
        WoodScan.Result result = scanOf(helper);
        // 9 stems; as many brown as red cap blocks, so the odd one goes to either side.
        helper.assertTrue(result.totalLogs() == 9, "9 stems count as 9 logs: " + result.logs());
        helper.assertTrue(result.logs().keySet().equals(java.util.Set.of(BROWN_MUSHROOM, RED_MUSHROOM))
                && Math.abs(result.logs().get(BROWN_MUSHROOM) - result.logs().get(RED_MUSHROOM)) == 1, "Split by caps: " + result.logs());
        clearMushrooms(helper);
        mushroom(helper, 1, 1, 6, Blocks.AIR, Blocks.BROWN_MUSHROOM_BLOCK);
        helper.assertTrue(scanOf(helper).logs().isEmpty(), "Caps alone are no logs: " + scanOf(helper).logs());
        clearMushrooms(helper);
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.MUSHROOM_STEM);
        helper.setBlock(new BlockPos(1, 2, 1), Blocks.MUSHROOM_STEM);
        helper.assertTrue(scanOf(helper).logs().equals(Map.of(BROWN_MUSHROOM, 1, RED_MUSHROOM, 1)),
                "Stems without a cap are half and half: " + scanOf(helper).logs());
        helper.succeed();
    }

    private static void clearMushrooms(GameTestHelper helper) {
        BlockPos.betweenClosed(0, 1, 0, 6, 8, 2).forEach(pos -> helper.setBlock(pos, Blocks.AIR));
    }

    /** Counts the items of many rolls at a mushroom stem (an empty roll counts as air). */
    private static Map<Item, Integer> sample(WoodScan.Result scan, boolean shears, boolean silkTouch) {
        RandomSource random = RandomSource.create(7L);
        Identifier stem = Identifier.withDefaultNamespace("mushroom_stem");
        Map<Item, Integer> items = new HashMap<>();
        for (int i = 0; i < SAMPLES; i++) {
            items.merge(LumberjackOutput.produce(scan, stem, shears, silkTouch, Set.of(), random).orElseThrow().stack().getItem(), 1,
                    Integer::sum);
        }
        return items;
    }

    private static boolean near(Map<Item, Integer> items, Item item, double expectedShare) {
        return Math.abs(items.getOrDefault(item, 0) / (double) SAMPLES - expectedShare) <= 0.005;
    }

    /**
     * Huge fungi give stems; the rare roll that gives a sapling for trees gives the fungus, the wart block or shroomlight
     * with equal chance, without shears and with "collect leaves" alike.
     */
    private static void fungusRareYield(GameTestHelper helper) {
        mushroom(helper, 1, 1, 4, Blocks.CRIMSON_STEM, Blocks.NETHER_WART_BLOCK);
        WoodScan.Result crimson = scanOf(helper);
        Map<Item, Integer> items = sample(crimson, false, false);
        helper.assertTrue(near(items, Items.CRIMSON_STEM, 0.9), "Stems are the main yield: " + items);
        // 10 % rare, of which sticks 55 and saplings 35 (no apples); the sapling share in three equal parts.
        double third = 0.1 * 35 / 90 / 3;
        helper.assertTrue(near(items, Items.CRIMSON_FUNGUS, third) && near(items, Items.NETHER_WART_BLOCK, third)
                && near(items, Items.SHROOMLIGHT, third), "Fungus, wart block and shroomlight alike: " + items);

        items = sample(crimson, true, false);
        third = 0.1 * 25 / 90 / 3;
        helper.assertTrue(near(items, Items.CRIMSON_FUNGUS, third) && near(items, Items.NETHER_WART_BLOCK, third)
                && near(items, Items.SHROOMLIGHT, third), "As often as saplings with collect leaves: " + items);

        items = sample(crimson, false, true);
        helper.assertTrue(near(items, Items.NETHER_WART_BLOCK, 0.1), "Silk Touch: the caps instead: " + items);

        clearMushrooms(helper);
        mushroom(helper, 1, 1, 4, Blocks.WARPED_STEM, Blocks.WARPED_WART_BLOCK);
        items = sample(scanOf(helper), false, false);
        helper.assertTrue(items.getOrDefault(Items.WARPED_FUNGUS, 0) > 0 && items.getOrDefault(Items.WARPED_WART_BLOCK, 0) > 0
                && items.getOrDefault(Items.CRIMSON_FUNGUS, 0) == 0, "Warped materials from warped fungi: " + items);
        helper.succeed();
    }

    /**
     * Brown and red huge mushrooms give mushroom blocks with Silk Touch only, also with shears; the stem at the work place
     * counts double for their mushrooms.
     */
    private static void mushroomSilkTouch(GameTestHelper helper) {
        mushroom(helper, 1, 1, 4, Blocks.MUSHROOM_STEM, Blocks.RED_MUSHROOM_BLOCK);
        WoodScan.Result red = scanOf(helper);
        for (boolean shears : new boolean[] {false, true}) {
            Map<Item, Integer> items = sample(red, shears, false);
            helper.assertTrue(near(items, Items.RED_MUSHROOM, 0.9) && near(items, Items.STICK, 0.1),
                    "Without Silk Touch mushrooms and sticks only: " + items);
        }
        Map<Item, Integer> items = sample(red, false, true);
        helper.assertTrue(near(items, Items.RED_MUSHROOM, 0.9) && near(items, Items.RED_MUSHROOM_BLOCK, 0.1),
                "Silk Touch: mushroom blocks as rare yield: " + items);

        for (int y = 1; y <= 4; y++) {
            helper.setBlock(new BlockPos(5, y, 5), Blocks.OAK_LOG);
        }
        items = sample(scanOf(helper), false, false);
        helper.assertTrue(near(items, Items.RED_MUSHROOM, 0.6), "4 stems doubled against 4 logs: " + items);
        helper.succeed();
    }

    /** Without a work point the Lumberjack finds a red huge mushroom of 4 stems and brings red mushrooms. */
    private static void worksInWorld(GameTestHelper helper) {
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        BlockPos jobBlockRelative = new BlockPos(1, 1, 1);
        TestSettlements.setBlock(helper, jobBlockRelative, ModBlocks.LUMBERJACK_BLOCK.get());
        mushroom(helper, 5, 3, 4, Blocks.MUSHROOM_STEM, Blocks.RED_MUSHROOM_BLOCK);
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        BlockPos jobBlock = helper.absolutePos(jobBlockRelative);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 2)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(Component.literal("Tester"));
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_AXE));
        helper.assertTrue(TestAssignments.assign(data, jobBlock, settler.getUUID(), "Tester", settlement.id(), List.of())
                == JobAssignments.AssignResult.OK, "Assignment failed");
        settler.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), jobBlock));
        helper.succeedWhen(() -> {
            JobBuffer buffer = settler.getWork().buffer(jobBlock);
            helper.assertTrue(holds(buffer, Items.RED_MUSHROOM),
                    "No red mushroom yet (status " + settler.getWork().status(jobBlock) + ")");
            helper.assertFalse(holds(buffer, Items.BROWN_MUSHROOM) || holds(buffer, Items.RED_MUSHROOM_BLOCK)
                    || holds(buffer, Items.MUSHROOM_STEM), "Only red mushrooms from a red huge mushroom");
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    private static boolean holds(JobBuffer buffer, Item item) {
        return buffer.stacks().stream().anyMatch(stack -> stack.is(item));
    }
}
