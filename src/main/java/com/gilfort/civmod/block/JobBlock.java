package com.gilfort.civmod.block;

import java.util.Map;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.item.JobBlockUpgradeItem;
import com.gilfort.civmod.mission.BoardUpgrades;
import com.gilfort.civmod.ownership.JobBlockAccess;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A JobBlock: offers one job to one NPC and anchors the settlement (vault {@code Systems/JobBlock.md}).
 * <p>
 * Registration in the settlement happens in {@link #onPlace} for every placement (players, commands, structures);
 * {@link #setPlacedBy} then applies the item level and gives the placing player feedback.
 * <p>
 * The block faces the player who places it (north when placed by code). Its model is also its shape ({@link JobBlockShapes}).
 */
public class JobBlock extends BaseEntityBlock {

    /** The way the block faces: toward the player who placed it. */
    public static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;

    private final Supplier<Job> jobType;
    /** The shape per facing, read from the model the first time it is asked for. */
    private volatile @Nullable Map<Direction, VoxelShape> shapes;

    /**
     * @param jobType    the offered job (resolved lazily, jobs register after blocks)
     * @param properties the block properties
     */
    public JobBlock(Supplier<Job> jobType, Properties properties) {
        super(properties);
        this.jobType = jobType;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Map<Direction, VoxelShape> perFacing = shapes;
        if (perFacing == null) {
            perFacing = JobBlockShapes.of(BuiltInRegistries.BLOCK.getKey(this));
            shapes = perFacing;
        }
        return perFacing.get(state.getValue(FACING));
    }

    /**
     * @return the offered job
     */
    public Job getJobType() {
        return jobType.get();
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new JobBlockEntity(pos, state);
    }

    /**
     * @return the race of a Center Block, empty for every other JobBlock
     */
    public Optional<Identifier> centerRace() {
        return Optional.empty();
    }

    /**
     * A JobBlock Upgrade item upgrades the block or names why not; either way the click is consumed, so the window does
     * not open and nothing is placed ({@link JobBlockUpgrade}). Only the server knows whether it upgrades: the arm swings
     * from there on an upgrade ({@link InteractionResult#SUCCESS_SERVER}, the client does not predict a swing) and not on
     * a refusal ({@link InteractionResult#CONSUME}). Sneaking skips this (vanilla), so the item does nothing then. A
     * Ledger on a Clerk JobBlock works the same way ({@link Ledgers}), and so does a
     * {@link ClerkUpgrade}, and a board upgrade on the Mission Board ({@link MissionBoardUpgrades}); other JobBlocks take
     * none.
     * A stranger of the settlement gets the refusal message of {@link JobBlockAccess} first, and the item is kept.
     */
    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
            BlockHitResult hitResult) {
        if (stack.is(ModItems.LEDGER.get()) && getJobType() == ModJobs.CLERK.get()) {
            return change(level, pos, player, (serverLevel, jobBlock) -> Ledgers.use(serverLevel, pos, jobBlock, player, stack));
        }
        Optional<ClerkUpgrade> clerkUpgrade = ClerkUpgrade.of(stack);
        if (clerkUpgrade.isPresent() && getJobType() == ModJobs.CLERK.get()) {
            return change(level, pos, player,
                    (serverLevel, jobBlock) -> ClerkUpgrades.use(serverLevel, jobBlock, player, stack, clerkUpgrade.get()));
        }
        Optional<Identifier> boardUpgrade = BoardUpgrades.of(level.registryAccess(), stack);
        if (boardUpgrade.isPresent() && getJobType().category() == JobCategory.MISSION) {
            return change(level, pos, player,
                    (serverLevel, jobBlock) -> MissionBoardUpgrades.use(serverLevel, jobBlock, player, stack, boardUpgrade.get()));
        }
        if (!(stack.getItem() instanceof JobBlockUpgradeItem upgrade)) {
            return super.useItemOn(stack, state, level, pos, player, hand, hitResult);
        }
        return change(level, pos, player,
                (serverLevel, jobBlock) -> JobBlockUpgrade.use(serverLevel, pos, jobBlock, player, stack, upgrade.targetLevel()));
    }

    /**
     * An item that changes the block is used on it: a stranger is refused, the click is consumed either way.
     *
     * @param change what the item does, true if it changed the block
     */
    private static InteractionResult change(Level level, BlockPos pos, Player player, BiPredicate<ServerLevel, JobBlockEntity> change) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS_SERVER;
        }
        boolean changed = JobBlockAccess.mayChangeOrTell(serverLevel, pos, player) && level.getBlockEntity(pos) instanceof JobBlockEntity jobBlock
                && change.test(serverLevel, jobBlock);
        return changed ? InteractionResult.SUCCESS_SERVER : InteractionResult.CONSUME;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof JobBlockEntity jobBlock) {
            // The block entity writes the info for the client itself (JobBlockEntity#writeClientSideData).
            player.openMenu(jobBlock);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level instanceof ServerLevel serverLevel && !oldState.is(this)) {
            // For commands / structures the block entity does not exist yet; its level is synced in onLoad.
            int jobLevel = level.getBlockEntity(pos) instanceof JobBlockEntity jobBlock ? jobBlock.getJobLevel() : SettlementRules.MIN_LEVEL;
            SettlementWorld.place(serverLevel, pos, getJobType(), jobLevel, centerRace());
            // A player's placement may run this after setPlacedBy: the entry gets the item's Ledgers and upgrades here.
            if (level.getBlockEntity(pos) instanceof JobBlockEntity jobBlock) {
                syncInstalled(serverLevel, pos, jobBlock);
            }
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity by, ItemStack itemStack) {
        super.setPlacedBy(level, pos, state, by, itemStack);
        if (level instanceof ServerLevel serverLevel && level.getBlockEntity(pos) instanceof JobBlockEntity jobBlock) {
            if (by instanceof ServerPlayer player) {
                SettlementWorld.placedByPlayer(serverLevel, pos, player, jobBlock.getJobLevel());
            } else {
                SettlementWorld.setLevel(serverLevel, pos, jobBlock.getJobLevel());
            }
            syncInstalled(serverLevel, pos, jobBlock);
        }
    }

    /** What was used on the block item goes to its settlement entry. */
    private static void syncInstalled(ServerLevel level, BlockPos pos, JobBlockEntity jobBlock) {
        SettlementWorld.setLedgers(level, pos, jobBlock.getLedgers());
        SettlementWorld.setBoardUpgrades(level, pos, jobBlock.getBoardUpgrades());
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        Containers.updateNeighboursAfterDestroy(state, level, pos);
    }
}
