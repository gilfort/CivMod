package com.gilfort.civmod.gametest;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the server side of the JobBlock look (vault {@code Systems/Look.md}, issue #518): the prop a JobBlock saves, the
 * developer command that sets it, the facing and the shape that follows the model. What the player sees is checked in the client
 * test checklist.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class JobBlockLookGameTests {

    private static final BlockPos AT = new BlockPos(3, 1, 3);
    private static final Identifier SMITH = CivMod.id("smith");
    private static final double EPSILON = 1.0E-6;
    /** The cart of the Miner Block: its model spans x 1 to 15, y 0 to 10 and z 2 to 14 (north). */
    private static final AABB MINER_NORTH = new AABB(1 / 16.0, 0.0, 2 / 16.0, 15 / 16.0, 10 / 16.0, 14 / 16.0);
    private static final double PLAYER_DISTANCE = 3.0;

    private JobBlockLookGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "job_block_look_prop_survives_a_save", JobBlockLookGameTests::propSurvivesASave);
            TestFunctions.register(helper, "job_block_look_command_sets_and_clears_the_prop", JobBlockLookGameTests::commandSetsAndClears);
            TestFunctions.register(helper, "job_block_look_command_refuses_a_non_operator", JobBlockLookGameTests::commandRefusesANonOperator);
            TestFunctions.register(helper, "job_block_look_command_needs_a_job_block", JobBlockLookGameTests::commandNeedsAJobBlock);
            TestFunctions.register(helper, "job_block_look_faces_the_player_north_by_code", JobBlockLookGameTests::facing);
            TestFunctions.register(helper, "job_block_look_shape_follows_the_model", JobBlockLookGameTests::shape);
            TestFunctions.register(helper, "job_block_look_broken_block_forgets_the_prop", JobBlockLookGameTests::brokenForgets);
        });
    }

    private static JobBlockEntity place(GameTestHelper helper, Block block) {
        helper.setBlock(AT, block);
        return helper.getBlockEntity(AT, JobBlockEntity.class);
    }

    /** An operator or not, a few blocks south of the block, looking at its middle. */
    private static OwnershipPlayer lookingAtTheBlock(GameTestHelper helper, boolean operator) {
        OwnershipPlayer player = OwnershipPlayer.of(helper, operator ? "op" : "guest", GameType.SURVIVAL, operator);
        Vec3 target = Vec3.atCenterOf(helper.absolutePos(AT));
        player.setPos(target.x, target.y - player.getEyeHeight(), target.z + PLAYER_DISTANCE);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        return player;
    }

    private static void run(GameTestHelper helper, OwnershipPlayer player, String command) {
        helper.getLevel().getServer().getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
    }

    private static @Nullable Identifier propOf(GameTestHelper helper) {
        return helper.getBlockEntity(AT, JobBlockEntity.class).getProp();
    }

    private static boolean sameBox(VoxelShape shape, AABB expected) {
        AABB bounds = shape.bounds();
        return Math.abs(bounds.minX - expected.minX) < EPSILON && Math.abs(bounds.maxX - expected.maxX) < EPSILON
                && Math.abs(bounds.minY - expected.minY) < EPSILON && Math.abs(bounds.maxY - expected.maxY) < EPSILON
                && Math.abs(bounds.minZ - expected.minZ) < EPSILON && Math.abs(bounds.maxZ - expected.maxZ) < EPSILON;
    }

    // ---------------------------------------------------------------- the saved prop

    /** The prop id survives a save and a load; a block without a prop stays without one. */
    private static void propSurvivesASave(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JobBlockEntity before = place(helper, ModBlocks.MINER_BLOCK.get());
        before.setProp(SMITH);
        JobBlockEntity after = new JobBlockEntity(before.getBlockPos(), before.getBlockState());
        CompoundTag saved = before.saveWithoutMetadata(level.registryAccess());
        after.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
        helper.assertValueEqual(after.getProp(), SMITH, "The prop after a save and a load");
        before.setProp(null);
        JobBlockEntity cleared = new JobBlockEntity(before.getBlockPos(), before.getBlockState());
        cleared.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), before.saveWithoutMetadata(level.registryAccess())));
        helper.assertTrue(cleared.getProp() == null, "A block without a prop stays without one");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the command

    /** The command sets a prop of any text on the block the player looks at (a bare id belongs to CivMod) and clears it again. */
    private static void commandSetsAndClears(GameTestHelper helper) {
        place(helper, ModBlocks.CRAFTSPERSON_BLOCK.get());
        OwnershipPlayer operator = lookingAtTheBlock(helper, true);
        run(helper, operator, "civmod prop set smith");
        helper.assertValueEqual(propOf(helper), SMITH, "A bare id sets the prop of CivMod");
        run(helper, operator, "civmod prop set jeweler:ring");
        helper.assertValueEqual(propOf(helper), Identifier.fromNamespaceAndPath("jeweler", "ring"), "Any id sets a prop, a model file or not");
        run(helper, operator, "civmod prop clear");
        helper.assertTrue(propOf(helper) == null, "The prop is cleared: " + propOf(helper));
        helper.assertTrue(!operator.chat().isEmpty(), "The command answers in the chat");
        helper.succeed();
    }

    /** A player without operator rights changes nothing. */
    private static void commandRefusesANonOperator(GameTestHelper helper) {
        place(helper, ModBlocks.CRAFTSPERSON_BLOCK.get());
        run(helper, lookingAtTheBlock(helper, true), "civmod prop set smith");
        run(helper, lookingAtTheBlock(helper, false), "civmod prop set alchemist");
        helper.assertValueEqual(propOf(helper), SMITH, "The prop stays as the operator set it");
        run(helper, lookingAtTheBlock(helper, false), "civmod prop clear");
        helper.assertValueEqual(propOf(helper), SMITH, "A non-operator cannot clear it either");
        helper.succeed();
    }

    /** Looking at something that is no JobBlock changes nothing and the player is told. */
    private static void commandNeedsAJobBlock(GameTestHelper helper) {
        helper.setBlock(AT, Blocks.STONE);
        OwnershipPlayer operator = lookingAtTheBlock(helper, true);
        run(helper, operator, "civmod prop set smith");
        helper.assertTrue(helper.getLevel().getBlockEntity(helper.absolutePos(AT)) == null, "Stone has no block entity");
        helper.assertTrue(operator.chat().size() == 1 && operator.chat().getFirst().toString().contains("civmod.command.prop.no_job_block"),
                "The player is told that no JobBlock is in sight: " + operator.chat());
        helper.succeed();
    }

    // ---------------------------------------------------------------- facing

    /** A player's placement turns the block toward the player; a block placed by code faces north. */
    private static void facing(GameTestHelper helper) {
        Block block = ModBlocks.MINER_BLOCK.get();
        helper.assertTrue(block.defaultBlockState().getValue(JobBlock.FACING) == Direction.NORTH, "The default is north");
        helper.setBlock(AT, block);
        helper.assertTrue(helper.getBlockState(AT).getValue(JobBlock.FACING) == Direction.NORTH, "Placed by code: north");
        OwnershipPlayer player = OwnershipPlayer.of(helper, "builder");
        for (Direction looking : Direction.Plane.HORIZONTAL) {
            player.setYRot(looking.toYRot());
            BlockPlaceContext context = new BlockPlaceContext(helper.getLevel(), player, InteractionHand.MAIN_HAND, new ItemStack(ModItems.MINER_BLOCK.get()),
                    new BlockHitResult(Vec3.atCenterOf(helper.absolutePos(AT)), Direction.UP, helper.absolutePos(AT).below(), false));
            BlockState placed = block.getStateForPlacement(context);
            helper.assertTrue(placed != null && placed.getValue(JobBlock.FACING) == looking.getOpposite(),
                    "A player looking " + looking + " places a block facing " + looking.getOpposite() + ": " + placed);
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- shape

    /**
     * The shape of the model is the collision shape: the cart of the Miner and the table of the Craftsperson are no full blocks, the
     * shape turns with the facing, and a block whose model is a plain cube stays a full block.
     */
    private static void shape(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(AT);
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            helper.setBlock(AT, ModBlocks.MINER_BLOCK.get().defaultBlockState().setValue(JobBlock.FACING, facing));
            BlockState state = helper.getBlockState(AT);
            VoxelShape collision = state.getCollisionShape(level, pos);
            AABB expected = switch (facing) {
                case EAST, WEST -> new AABB(MINER_NORTH.minZ, MINER_NORTH.minY, MINER_NORTH.minX, MINER_NORTH.maxZ, MINER_NORTH.maxY, MINER_NORTH.maxX);
                default -> MINER_NORTH;
            };
            helper.assertTrue(sameBox(collision, expected), "The cart of the Miner facing " + facing + " spans " + collision.bounds() + ", not " + expected);
            helper.assertTrue(sameBox(state.getShape(level, pos), expected), "The outline is the collision shape facing " + facing);
        }
        helper.setBlock(AT, ModBlocks.CRAFTSPERSON_BLOCK.get());
        helper.assertTrue(Math.abs(helper.getBlockState(AT).getCollisionShape(level, pos).max(Direction.Axis.Y) - 10 / 16.0) < EPSILON,
                "The table of the Craftsperson is 10 pixels high");
        // Any JobBlock whose model is still a plain cube; the Mission Board stays one until the board story.
        helper.setBlock(AT, ModBlocks.MISSION_BOARD.get());
        helper.assertTrue(Block.isShapeFullBlock(helper.getBlockState(AT).getCollisionShape(level, pos)), "A block with a cube model stays a full block");
        helper.succeed();
    }

    // ---------------------------------------------------------------- broken block

    /** A broken block forgets its prop: the item carries none, and a block placed again shows the standard prop. */
    private static void brokenForgets(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        place(helper, ModBlocks.MINER_BLOCK.get()).setProp(SMITH);
        JobBlockEntity chosen = helper.getBlockEntity(AT, JobBlockEntity.class);
        helper.assertTrue(chosen.collectComponents().stream().noneMatch(component -> component.type().toString().contains("prop")),
                "The item carries no prop: " + chosen.collectComponents());
        level.destroyBlock(helper.absolutePos(AT), false);
        helper.assertTrue(helper.getBlockState(AT).isAir(), "The block is broken");
        helper.assertTrue(place(helper, ModBlocks.MINER_BLOCK.get()).getProp() == null, "A block placed again shows the standard prop");
        helper.succeed();
    }
}
