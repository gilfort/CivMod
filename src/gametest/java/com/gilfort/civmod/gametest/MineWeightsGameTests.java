package com.gilfort.civmod.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.MinerWeights;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for {@code /civmod weights scan}. The weight tables are global, so each test has its own environment and removes
 * the file it wrote.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MineWeightsGameTests {

    private static final Identifier STONE = Identifier.withDefaultNamespace("stone");
    /** How far from the test the scanned chunk lies: untouched flat world without any stone or ore. */
    private static final int AWAY = 4096;
    private static final int NETHERRACK_LAYERS = 64;

    private MineWeightsGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "mine_weights_command", MineWeightsGameTests::overworld);
            TestFunctions.register(helper, "mine_weights_command_nether", MineWeightsGameTests::nether);
        });
    }

    /**
     * Only operators may scan. The most frequent block of each group is 100, the others are in proportion and at least 0.1,
     * the stone share stays. The written file replaces the data pack table of the Miner until it is gone.
     */
    private static void overworld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Path file = table("overworld");
        delete(file);
        MinerWeights shipped = MinerWeights.get();
        MinerWeights netherBefore = MinerWeights.nether();
        BlockPos corner = chunkCorner(helper.absolutePos(BlockPos.ZERO).offset(AWAY, 0, 0)).atY(100);
        level.getChunk(corner);
        // 256 netherrack, 64 glowstone, 1 magma; 1280 iron, 640 coal, 1 diamond ore.
        fill(level, corner, 0, 256, Blocks.NETHERRACK);
        fill(level, corner, 1, 64, Blocks.GLOWSTONE);
        fill(level, corner, 2, 1, Blocks.MAGMA_BLOCK);
        fill(level, corner, 3, 1280, Blocks.IRON_ORE);
        fill(level, corner, 8, 640, Blocks.COAL_ORE);
        fill(level, corner, 11, 1, Blocks.DIAMOND_ORE);

        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        stranger.setPos(Vec3.atCenterOf(corner));
        operator.setPos(Vec3.atCenterOf(corner));
        level.getServer().getCommands().performPrefixedCommand(stranger.createCommandSourceStack(), "civmod weights scan 0");

        helper.startSequence()
                .thenIdle(5)
                .thenExecute(() -> {
                    helper.assertFalse(Files.exists(file), "A player without operator rights scans nothing");
                    level.getServer().getCommands().performPrefixedCommand(operator.createCommandSourceStack(), "civmod weights scan 0");
                })
                .thenWaitUntil(() -> helper.assertTrue(Files.exists(file), "No table written yet"))
                .thenExecute(() -> {
                    try {
                        MinerWeights written = read(file);
                        helper.assertValueEqual(written.stones(),
                                Map.of(id("netherrack"), 100.0, id("glowstone"), 25.0, id("magma_block"), 0.391), "Stones");
                        helper.assertValueEqual(written.ores(),
                                Map.of(id("iron_ore"), 100.0, id("coal_ore"), 50.0, id("diamond_ore"), 0.1), "Ores");
                        helper.assertTrue(written.stoneShareLevel1() == shipped.stoneShareLevel1()
                                && written.stoneSharePerLevel() == shipped.stoneSharePerLevel(), "The stone share stays: " + written);
                        helper.assertValueEqual(MinerWeights.get(), written, "The file is in force right after the scan");
                        helper.assertTrue(MinerWeights.get().weight(STONE, true) == shipped.unknownStone(),
                                "The file replaces the data pack table, so stone is no longer listed");
                        helper.assertValueEqual(MinerWeights.nether(), netherBefore, "The Netherminer table is untouched");
                        MinerWeights.loadConfigFiles();
                        helper.assertValueEqual(MinerWeights.get(), written, "The file has priority when loaded again");
                    } finally {
                        delete(file);
                        MinerWeights.loadConfigFiles();
                        clear(level, corner);
                    }
                    helper.assertValueEqual(MinerWeights.get(), shipped, "Without the file the data pack table is back");
                })
                .thenSucceed();
    }

    /** In the Nether the command writes the Netherminer's table and leaves the Miner's alone. */
    private static void nether(GameTestHelper helper) {
        ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
        Path file = table("the_nether");
        delete(file);
        MinerWeights shipped = MinerWeights.nether();
        MinerWeights miner = MinerWeights.get();
        BlockPos corner = chunkCorner(helper.absolutePos(BlockPos.ZERO).offset(AWAY, 0, 0)).atY(100);
        nether.getChunk(corner);
        // The chunk has terrain of its own; enough netherrack to be the most frequent stone whatever that is.
        fill(nether, corner, 0, NETHERRACK_LAYERS * 256, Blocks.NETHERRACK);
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);
        helper.getLevel().getServer().getCommands().performPrefixedCommand(
                operator.createCommandSourceStack().withLevel(nether).withPosition(Vec3.atCenterOf(corner)), "civmod weights scan 0");

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(Files.exists(file), "No table written yet"))
                .thenExecute(() -> {
                    try {
                        MinerWeights written = read(file);
                        helper.assertTrue(written.stones().getOrDefault(id("netherrack"), 0.0) == 100.0, "Netherrack leads: " + written);
                        helper.assertTrue(written.stoneShareLevel1() == shipped.stoneShareLevel1(), "The stone share stays: " + written);
                        helper.assertValueEqual(MinerWeights.nether(), written, "The Netherminer uses the file");
                        helper.assertValueEqual(MinerWeights.get(), miner, "The Miner table is untouched");
                    } finally {
                        delete(file);
                        MinerWeights.loadConfigFiles();
                        fill(nether, corner, 0, NETHERRACK_LAYERS * 256, Blocks.AIR);
                    }
                    helper.assertValueEqual(MinerWeights.nether(), shipped, "Without the file the data pack table is back");
                })
                .thenSucceed();
    }

    private static Identifier id(String path) {
        return Identifier.withDefaultNamespace(path);
    }

    private static Path table(String dimension) {
        return FMLPaths.CONFIGDIR.get().resolve("civmod/weights/minecraft/" + dimension + ".json");
    }

    private static BlockPos chunkCorner(BlockPos pos) {
        return new BlockPos(pos.getX() & ~15, pos.getY(), pos.getZ() & ~15);
    }

    /** Sets {@code count} blocks in the chunk, layer by layer from the given layer above the corner. */
    private static void fill(ServerLevel level, BlockPos corner, int layer, int count, Block block) {
        for (int i = 0; i < count; i++) {
            level.setBlock(corner.offset(i % 16, layer + i / 256, i / 16 % 16), block.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void clear(ServerLevel level, BlockPos corner) {
        fill(level, corner, 0, 256 * 12, Blocks.AIR);
    }

    private static MinerWeights read(Path file) {
        try {
            return MinerWeights.merge(List.of(JsonParser.parseString(Files.readString(file))));
        } catch (IOException e) {
            throw new AssertionError("Unreadable " + file, e);
        }
    }

    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new AssertionError("Cannot delete " + file, e);
        }
    }
}
