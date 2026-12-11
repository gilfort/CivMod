package com.gilfort.civmod.job;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the search for the crafting stations around a JobBlock (vault {@code Systems/Producing Jobs.md}). The
 * JobBlocks are settlement data only and stand high above the test, so the sections around them hold nothing else.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class StationSearchGameTests {

    private static final TagKey<Block> STATION = TagKey.create(Registries.BLOCK, CivMod.id("stations/stonemason"));
    /** How far above the test the JobBlock is. */
    private static final int HIGH = 40;

    private StationSearchGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("station_search_lone_section")),
                    (Consumer<GameTestHelper>) StationSearchGameTests::loneSection);
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("station_search_border")),
                    (Consumer<GameTestHelper>) StationSearchGameTests::border);
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("station_search_equal_distance")),
                    (Consumer<GameTestHelper>) StationSearchGameTests::equalDistance);
        });
    }

    /** A station that is the only block of its chunk section is found. */
    private static void loneSection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        JobBlockSite site = site(new SettlementData(), jobBlock);
        BlockPos station = jobBlock.offset(9, 8, -9);
        helper.assertTrue(level.getChunkAt(station).getSection(level.getSectionIndex(station.getY())).hasOnlyAir(),
                "The section starts empty");
        level.setBlockAndUpdate(station, Blocks.STONECUTTER.defaultBlockState());

        List<BlockPos> found = ProducingLoop.stationsAround(level, site, STATION);

        level.removeBlock(station, false);
        helper.assertTrue(found.equals(List.of(station)), "Found: " + found);
        helper.succeed();
    }

    /** A station just inside the border is found, one a block further out is not, though both are in reach. */
    private static void border(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        SettlementData data = new SettlementData();
        // The Center Block stands 20 blocks west, so only the JobBlock's own circle of 10 blocks reaches east.
        TestSettlements.place(data, jobBlock.west(20), ModJobs.LUMBERJACK.get(), 1);
        JobBlockSite site = site(data, jobBlock);
        BlockPos inside = jobBlock.east(10);
        BlockPos outside = jobBlock.east(11);
        level.setBlockAndUpdate(inside, Blocks.STONECUTTER.defaultBlockState());
        level.setBlockAndUpdate(outside, Blocks.STONECUTTER.defaultBlockState());

        List<BlockPos> found = ProducingLoop.stationsAround(level, site, STATION);

        level.removeBlock(inside, false);
        level.removeBlock(outside, false);
        helper.assertTrue(found.equals(List.of(inside)), "Found: " + found);
        helper.succeed();
    }

    /** Stations come nearest first; equally distant ones by z, then y, then x, which settles who gets which station. */
    private static void equalDistance(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = jobBlock(helper);
        JobBlockSite site = site(new SettlementData(), jobBlock);
        List<BlockPos> expected = List.of(jobBlock.east(2), jobBlock.north(3), jobBlock.below(3), jobBlock.west(3), jobBlock.east(3),
                jobBlock.above(3), jobBlock.south(3));
        expected.forEach(pos -> level.setBlockAndUpdate(pos, Blocks.STONECUTTER.defaultBlockState()));

        List<BlockPos> found = ProducingLoop.stationsAround(level, site, STATION);

        expected.forEach(pos -> level.removeBlock(pos, false));
        helper.assertTrue(found.equals(expected), "Found: " + found);
        helper.succeed();
    }

    private static BlockPos jobBlock(GameTestHelper helper) {
        return helper.absolutePos(new BlockPos(2, HIGH, 2));
    }

    /** The site of a new level-1 JobBlock in data of the test's own, so nothing is left behind in the world's. */
    private static JobBlockSite site(SettlementData data, BlockPos jobBlock) {
        TestSettlements.place(data, jobBlock, ModJobs.LUMBERJACK.get(), 1);
        Settlement settlement = data.settlementAt(jobBlock).orElseThrow();
        return new JobBlockSite(settlement, settlement.block(jobBlock).orElseThrow());
    }
}
