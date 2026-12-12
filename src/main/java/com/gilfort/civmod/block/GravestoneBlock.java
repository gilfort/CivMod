package com.gilfort.civmod.block;

import java.util.Map;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.GraveReading;
import com.gilfort.civmod.npc.Graves;
import com.gilfort.civmod.npc.SettlerRevival;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The Gravestone (vault {@code Jobs/Undertaker.md}): the block an Undertaker puts on a grave spot, holding the dead settler
 * ({@link GravestoneBlockEntity}). A player can craft, place and break one like any block; a hand-placed one holds nobody.
 * <p>
 * Every Gravestone, empty or not, resists explosions and no piston moves it. Both are properties of the block and no block state,
 * because a grave is told from a decoration by its block entity. It does no work per tick.
 * <p>
 * A right click with a revival item brings back the settler the grave holds, while its window runs. Any other right click on a grave
 * opens a screen that reads it out.
 */
public final class GravestoneBlock extends BaseEntityBlock {

    /** The way the stone faces: the way the player who marked the spot looked at it. */
    public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

    /**
     * The slab and the stone of {@code models/block/gravestone.json}, drawn for north; the other ways are turned from it. A change to
     * the model needs the same change here.
     */
    private static final Map<Direction, VoxelShape> SHAPES = Shapes
            .rotateHorizontal(Shapes.or(Block.box(2.0, 0.0, 2.0, 14.0, 2.0, 14.0), Block.box(4.0, 2.0, 9.0, 12.0, 14.0, 13.0)));

    /**
     * @param properties the block properties; the registration sets how hard the stone is to break and to blow up
     */
    public GravestoneBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new GravestoneBlockEntity(pos, state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    /**
     * A revival item revives the settler of a grave whose window runs, and is used up like for a corpse. Anything else, a memorial
     * and a Gravestone that holds nobody included, falls through to the click without an item.
     */
    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hitResult) {
        if (SettlerRevival.isRevivalItem(stack) && level instanceof ServerLevel serverLevel
                && Graves.revive(serverLevel, pos, player.getName()).isPresent()) {
            stack.consume(1, player);
            return InteractionResult.SUCCESS_SERVER;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hitResult);
    }

    /**
     * Opens the screen of the grave. Only the server knows whether the stone holds a settler: a Gravestone that holds nobody does
     * nothing, so a block can still be put against it.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        Optional<GraveReading> reading = level.getBlockEntity(pos) instanceof GravestoneBlockEntity grave ? Graves.reading(serverLevel, grave)
                : Optional.empty();
        if (player instanceof ServerPlayer serverPlayer && reading.isPresent()) {
            PacketDistributor.sendToPlayer(serverPlayer, reading.get());
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }
}
