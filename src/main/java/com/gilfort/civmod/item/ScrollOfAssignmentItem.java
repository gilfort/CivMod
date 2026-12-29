package com.gilfort.civmod.item;

import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.api.BiomePosition;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.entertainment.Stage;
import com.gilfort.civmod.inn.GuestBeds;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.job.BiomeBonuses;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.menu.BiomeBonusText;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.ownership.JobBlockAccess;
import com.gilfort.civmod.ownership.SettlerAccess;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.settlement.Apprentice;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.GuardPosts;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.Warehouses;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.capabilities.Capabilities;

/**
 * The Scroll of Assignment (vault {@code Systems/Scroll of Assignment.md}).
 * <ul>
 * <li>Shift + right-click a JobBlock: bind to it.</li>
 * <li>Bound to a JobBlock, right-click a block (or water): cycle work POI → collect → drop-off → removed; bound to a
 * Clerk JobBlock: a container cycles storage → removed, any other block stand spot → removed; bound to a Pantry, a bed
 * is bound as a guest bed of its inn and unbound by a second click; bound to an Infirmary, a bed is bound to it and
 * unbound the same way.</li>
 * <li>Bound to a Clerk JobBlock (a Warehouse), right-click another Clerk JobBlock: link / unlink it as Served Clerk.</li>
 * <li>Bound to a JobBlock, right-click a settler: open the {@link JobPicker job picker} and assign the chosen Job.</li>
 * <li>Shift + right-click a settler: bind to the settler (NPC settings, e.g. bed later).</li>
 * <li>Shift + right-click air: clear the binding.</li>
 * </ul>
 * Scroll actions take priority over normal block use ({@link #onItemUseFirst}).
 */
public class ScrollOfAssignmentItem extends Item {

    /**
     * @param properties the item properties
     */
    public ScrollOfAssignmentItem(Properties properties) {
        super(properties);
    }

    /**
     * @param stack a scroll
     * @return its binding
     */
    public static Optional<ScrollBinding> binding(ItemStack stack) {
        return Optional.ofNullable(stack.get(ModDataComponents.SCROLL_BINDING.get()));
    }

    /**
     * The scroll is not used up in a crafting recipe (the JobBlock Upgrade recipes): it comes back like a bucket, with
     * its binding.
     */
    @Override
    public ItemStackTemplate getCraftingRemainder(ItemInstance instance) {
        return instance instanceof ItemStack stack && !stack.isEmpty() ? ItemStackTemplate.fromNonEmptyStack(stack, 1) : new ItemStackTemplate(this);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return stack.has(ModDataComponents.SCROLL_BINDING.get());
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Player player = context.getPlayer();
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (player == null) {
            return InteractionResult.PASS;
        }
        if (player.isSecondaryUseActive()) {
            if (!(level.getBlockState(pos).getBlock() instanceof JobBlock jobBlock)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                bindJobBlock(stack, serverPlayer, pos, jobBlock.getJobType());
            }
            return InteractionResult.SUCCESS;
        }
        Optional<java.util.UUID> boundSettler = binding(stack).flatMap(ScrollBinding::settler);
        if (boundSettler.isPresent()) {
            if (!(level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.AbstractBedBlock)) {
                return InteractionResult.PASS;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                assignBed(stack, serverPlayer, boundSettler.get(), pos);
            }
            return InteractionResult.SUCCESS;
        }
        Optional<BlockPos> bound = binding(stack).flatMap(ScrollBinding::jobBlock);
        if (bound.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            cyclePoint(stack, serverPlayer, bound.get(), pos);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        BlockHitResult hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.SOURCE_ONLY);
        if (player.isSecondaryUseActive()) {
            if (hit.getType() == HitResult.Type.MISS && binding(stack).isPresent()) {
                stack.remove(ModDataComponents.SCROLL_BINDING.get());
                player.sendOverlayMessage(Component.translatable("civmod.scroll.cleared"));
                return InteractionResult.SUCCESS;
            }
            return InteractionResult.PASS;
        }
        // Water is not a block hit for onItemUseFirst; handle Fisherman work places here.
        Optional<BlockPos> bound = binding(stack).flatMap(ScrollBinding::jobBlock);
        if (bound.isPresent() && hit.getType() == HitResult.Type.BLOCK && level.getFluidState(hit.getBlockPos()).is(FluidTags.WATER)) {
            if (player instanceof ServerPlayer serverPlayer) {
                cyclePoint(stack, serverPlayer, bound.get(), hit.getBlockPos());
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (!(target instanceof Settler settler)) {
            return InteractionResult.PASS;
        }
        if (player instanceof ServerPlayer serverPlayer) {
            // interactLivingEntity may receive a copy in creative mode; edit the stack in the hand.
            ItemStack held = serverPlayer.getItemInHand(hand);
            if (serverPlayer.isSecondaryUseActive()) {
                held.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.settler(settler.getUUID(), settler.getName().getString()));
                serverPlayer.sendOverlayMessage(Component.translatable("civmod.scroll.bound_settler", settler.getName()));
            } else {
                binding(held).flatMap(ScrollBinding::jobBlock).ifPresentOrElse(
                        jobBlock -> assign(held, serverPlayer, jobBlock, settler),
                        () -> serverPlayer.sendOverlayMessage(Component.translatable("civmod.scroll.not_bound").withStyle(ChatFormatting.RED)));
            }
        }
        return InteractionResult.SUCCESS;
    }

    private static void assignBed(ItemStack stack, ServerPlayer player, java.util.UUID settler, BlockPos clicked) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        Optional<com.gilfort.civmod.settlement.Settlement> settlement = data.settlements().stream()
                .filter(s -> s.members().contains(settler)).findFirst();
        if (!SettlerAccess.mayChangeOrTell(level, settler, player)) {
            return;
        }
        Optional<java.util.UUID> previous = SettlerBeds.head(level, clicked)
                .flatMap(head -> settlement.map(s -> s.beds().get(head)));
        String label = binding(stack).map(ScrollBinding::label).orElse("?");
        SettlerBeds.AssignResult result = SettlerBeds.assign(level, data, settlement, settler, clicked);
        Component message = switch (result) {
            case ASSIGNED -> Component.translatable("civmod.scroll.bed.assigned", label);
            case TRANSFERRED -> Component.translatable("civmod.scroll.bed.transferred", label,
                    previous.map(level::getEntity).map(entity -> entity.getName()).orElse(Component.literal("?")));
            case RELEASED -> Component.translatable("civmod.scroll.bed.released");
            case NOT_A_BED -> Component.translatable("civmod.scroll.bed.not_a_bed").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case SPAWN_BED -> Component.translatable("civmod.scroll.bed.spawn_bed").withStyle(ChatFormatting.RED);
            case HOMELESS -> Component.translatable("civmod.scroll.bed.homeless", label).withStyle(ChatFormatting.RED);
            case GUEST_BED -> Component.translatable("civmod.scroll.bed.guest_bed").withStyle(ChatFormatting.RED);
            case INFIRMARY_BED -> Component.translatable("civmod.scroll.bed.infirmary_bed").withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /** Bound to a Pantry, right-click a bed: binds it as a guest bed of the inn, a second click unbinds it. */
    private static void toggleGuestBed(ServerPlayer player, BlockPos pantry, BlockPos bed) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        GuestBeds.Result result = GuestBeds.toggle(level, data, pantry, bed);
        Optional<SettlementBlock> block = JobBlockSite.blockAt(level, pantry);
        int held = data.settlementAt(pantry).map(found -> found.inn().bedsOf(pantry).size()).orElse(0);
        int capacity = block.map(found -> InnRules.get().bedCapacity(found.level())).orElse(0);
        Component message = switch (result) {
            case BOUND -> Component.translatable("civmod.scroll.guest_bed.bound", held, capacity);
            case BOUND_OVER_LIMIT -> Component.translatable("civmod.scroll.guest_bed.over_limit", CivModConfig.MAX_INNS_PER_SETTLEMENT.get())
                    .withStyle(ChatFormatting.RED);
            case UNBOUND -> Component.translatable("civmod.scroll.guest_bed.unbound", held, capacity);
            case NOT_A_BED -> Component.translatable("civmod.scroll.bed.not_a_bed").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_FAR -> Component.translatable("civmod.scroll.guest_bed.too_far", EntertainmentRules.get().tavernRadius())
                    .withStyle(ChatFormatting.RED);
            case FULL -> Component.translatable("civmod.scroll.guest_bed.full", capacity).withStyle(ChatFormatting.RED);
            case TAKEN -> Component.translatable("civmod.scroll.guest_bed.taken").withStyle(ChatFormatting.RED);
            case SPAWN_BED -> Component.translatable("civmod.scroll.bed.spawn_bed").withStyle(ChatFormatting.RED);
            case NO_PANTRY -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /** Bound to an Infirmary, right-click a bed: binds it as a bed for patients, a second click unbinds it. */
    private static void toggleInfirmaryBed(ServerPlayer player, BlockPos infirmary, BlockPos bed) {
        ServerLevel level = player.level();
        InfirmaryBeds.Result result = InfirmaryBeds.toggle(level, infirmary, bed);
        Optional<SettlementBlock> block = JobBlockSite.blockAt(level, infirmary);
        int held = block.map(InfirmaryBeds::bound).orElse(0);
        int capacity = block.map(InfirmaryBeds::capacity).orElse(0);
        Component message = switch (result) {
            case BOUND -> Component.translatable("civmod.scroll.infirmary_bed.bound", held, capacity);
            case UNBOUND -> Component.translatable("civmod.scroll.infirmary_bed.unbound", held, capacity);
            case NOT_A_BED -> Component.translatable("civmod.scroll.bed.not_a_bed").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_FAR -> Component.translatable("civmod.scroll.infirmary_bed.too_far", block.map(InfirmaryBeds::radius).orElse(0))
                    .withStyle(ChatFormatting.RED);
            case FULL -> Component.translatable("civmod.scroll.infirmary_bed.full", capacity).withStyle(ChatFormatting.RED);
            case TAKEN -> Component.translatable("civmod.scroll.infirmary_bed.taken").withStyle(ChatFormatting.RED);
            case SPAWN_BED -> Component.translatable("civmod.scroll.bed.spawn_bed").withStyle(ChatFormatting.RED);
            case NO_INFIRMARY -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    private static void bindJobBlock(ItemStack stack, ServerPlayer player, BlockPos pos, Job jobType) {
        if (JobBlockSite.at(player.level(), pos).isEmpty()) {
            player.sendOverlayMessage(Component.translatable("civmod.scroll.job_block_unregistered").withStyle(ChatFormatting.RED));
            return;
        }
        stack.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.jobBlock(pos, jobType.displayName().getString()));
        player.sendOverlayMessage(Component.translatable("civmod.scroll.bound_job_block", jobType.displayName(), pos.toShortString()));
    }

    private static Optional<SettlementBlock> boundBlock(ItemStack stack, ServerPlayer player, BlockPos jobBlock) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(player.level(), jobBlock);
        if (block.isEmpty()) {
            stack.remove(ModDataComponents.SCROLL_BINDING.get());
            player.sendOverlayMessage(Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED));
        }
        return block;
    }

    private static void cyclePoint(ItemStack stack, ServerPlayer player, BlockPos jobBlock, BlockPos target) {
        Optional<SettlementBlock> block = boundBlock(stack, player, jobBlock);
        if (block.isEmpty()) {
            return;
        }
        ServerLevel level = player.level();
        // Every point, bed and link below changes the JobBlock's settlement: a stranger's scroll changes nothing (spec #490).
        if (!JobBlockAccess.mayChangeOrTell(level, jobBlock, player)) {
            return;
        }
        Job jobType = block.get().jobType();
        if (ClerkStorage.isPantry(block.get()) && SettlerBeds.head(level, target).isPresent()) {
            toggleGuestBed(player, jobBlock, target);
            return;
        }
        if (InfirmaryBeds.isInfirmary(block.get()) && SettlerBeds.head(level, target).isPresent()) {
            toggleInfirmaryBed(player, jobBlock, target);
            return;
        }
        if (ClerkStorage.isClerk(block.get()) || ClerkStorage.isPantry(block.get())) {
            if (ClerkStorage.isClerk(block.get()) && !target.equals(jobBlock)
                    && JobBlockSite.blockAt(level, target).filter(ClerkStorage::isClerk).isPresent()) {
                linkServedClerk(player, jobBlock, target);
            } else {
                cycleClerkPoint(player, jobBlock, target);
            }
            return;
        }
        if (Stage.isStage(block.get())) {
            cycleSoundCenter(player, jobBlock, target);
            return;
        }
        if (jobType.category() == JobCategory.GUARD && !isContainer(level, target)) {
            toggleGuardPoint(player, jobBlock, target);
            return;
        }
        if (GraveSpots.isMortuary(block.get()) && !isContainer(level, target)) {
            toggleGraveSpot(player, jobBlock, target);
            return;
        }
        // A station of a Specialization offered here is a work point too; each Job then works only at its own stations.
        Optional<Job> workJob = workPlaceJob(level, block.get(), target);
        boolean container = isContainer(level, target);
        JobAssignments.PointResult result = JobAssignments.cyclePoint(SettlementData.get(level), jobBlock, target, workJob.isPresent(), container,
                clickFacing(player));
        Component message = switch (result) {
            case WORK -> workPointMessage(level, workJob.orElse(jobType), target);
            case COLLECT -> Component.translatable("civmod.scroll.point.collect");
            case DROP_OFF -> Component.translatable("civmod.scroll.point.drop_off");
            case REMOVED -> Component.translatable("civmod.scroll.point.removed");
            case NO_JOB_BLOCK -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_MANY -> Component.translatable("civmod.scroll.point.too_many", SettlementBlock.MAX_WORK_POINTS).withStyle(ChatFormatting.RED);
            case INVALID -> Component.translatable("civmod.scroll.point.invalid", jobType.displayName(),
                    jobType.workPlaceName()).withStyle(ChatFormatting.RED);
            case STORAGE, STAND_SPOT, STORAGE_FULL, TOO_MANY_SPOTS, TAKEN, SOUND_CENTER, TOO_FAR ->
                    throw new IllegalStateException("Clerk or Stage result for " + jobType);
        };
        player.sendOverlayMessage(message);
    }

    /**
     * The action bar text of a new work point (vault {@code Systems/JobBlock.md}, decisions on biome bonuses): the Job,
     * then the point's biome and the effects its biome bonuses give the Job ("Work place for Miner added · Desert · Ore
     * chance ×1.5"); a Job whose biome is not read at its work place gets no biome.
     *
     * @param level  the level
     * @param job    the Job working at the point
     * @param target the work point
     * @return the text
     */
    public static Component workPointMessage(ServerLevel level, Job job, BlockPos target) {
        Component added = Component.translatable("civmod.scroll.point.work", job.displayName());
        if (BiomeBonuses.position(job) != BiomePosition.WORK_PLACE) {
            return added;
        }
        return BiomeBonusText.line(job, CivModApi.biomeBonusAt(level, job, target))
                .<Component>map(line -> Component.empty().append(added).append(" · ").append(line)).orElse(added);
    }

    /** Bound to a Clerk JobBlock (a Warehouse), right-click another Clerk JobBlock: links or unlinks it as Served Clerk. */
    private static void linkServedClerk(ServerPlayer player, BlockPos warehouse, BlockPos target) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        Warehouses.LinkResult result = Warehouses.link(data, warehouse, target);
        Optional<Settlement> settlement = data.settlementAt(warehouse);
        Component targetName = JobBlockSite.blockAt(level, target).map(ClerkStorage::name).orElse(Component.literal("?"));
        Component message = switch (result) {
            case LINKED -> Component.translatable("civmod.scroll.served.linked", targetName, JobBlockSite.blockAt(level, warehouse)
                    .map(block -> block.served().size()).orElse(0), JobBlockSite.blockAt(level, warehouse)
                    .map(block -> SettlementRules.servedClerks(block.level())).orElse(0));
            case UNLINKED -> Component.translatable("civmod.scroll.served.unlinked", targetName);
            case NOT_A_CLERK, SELF -> Component.translatable("civmod.scroll.served.not_a_clerk").withStyle(ChatFormatting.RED);
            case OWN_DELIVERYMEN -> Component.translatable("civmod.scroll.served.own_deliverymen", targetName).withStyle(ChatFormatting.RED);
            case TAKEN -> Component.translatable("civmod.scroll.served.taken", settlement.flatMap(found -> Warehouses.servedBy(found, target))
                    .map(ClerkStorage::name).orElse(Component.literal("?"))).withStyle(ChatFormatting.RED);
            case CHAIN -> Component.translatable("civmod.scroll.served.chain").withStyle(ChatFormatting.RED);
            case FULL -> Component.translatable("civmod.scroll.served.full", JobBlockSite.blockAt(level, warehouse)
                    .map(block -> SettlementRules.servedClerks(block.level())).orElse(0)).withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /**
     * @param player the player who clicked
     * @return the facing a new work point or stand spot gets: the reverse of the player's look direction, so a settler
     *         there looks at the player
     */
    static Direction clickFacing(ServerPlayer player) {
        return player.getDirection().getOpposite();
    }

    /** Clerk points: a container cycles storage → removed, any other block stand spot → removed. */
    private static void cycleClerkPoint(ServerPlayer player, BlockPos clerk, BlockPos target) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        Direction facing = clickFacing(player);
        JobAssignments.PointResult result = JobAssignments.cycleClerkPoint(data, clerk, target, isContainer(level, target),
                isStandable(level, target), facing);
        Component message = switch (result) {
            case STORAGE -> Component.translatable("civmod.scroll.point.storage", JobBlockSite.blockAt(level, clerk)
                    .map(block -> block.storage().size()).orElse(0), JobBlockSite.blockAt(level, clerk)
                    .map(block -> SettlementRules.clerkStorage(block.level())).orElse(0));
            case STAND_SPOT -> Component.translatable("civmod.scroll.point.stand_spot", JobBlockSite.blockAt(level, clerk)
                    .map(block -> block.standSpots().size()).orElse(0), facing.getName());
            case REMOVED -> Component.translatable("civmod.scroll.point.removed");
            case NO_JOB_BLOCK -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case STORAGE_FULL -> Component.translatable("civmod.scroll.point.storage_full", JobBlockSite.blockAt(level, clerk)
                    .map(block -> SettlementRules.clerkStorage(block.level())).orElse(0)).withStyle(ChatFormatting.RED);
            case TOO_MANY_SPOTS -> Component.translatable("civmod.scroll.point.too_many_spots", SettlementRules.MAX_STAND_SPOTS)
                    .withStyle(ChatFormatting.RED);
            case TAKEN -> Component.translatable("civmod.scroll.point.taken", JobAssignments.storageOwner(data, target)
                    .map(ClerkStorage::name).orElse(Component.literal("?"))).withStyle(ChatFormatting.RED);
            case INVALID, WORK, COLLECT, DROP_OFF, TOO_MANY, SOUND_CENTER, TOO_FAR -> Component.translatable("civmod.scroll.point.clerk_invalid")
                    .withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /** Bound to a Guard Post: a click on a block that is no container sets a numbered guard point, a second click removes it. */
    private static void toggleGuardPoint(ServerPlayer player, BlockPos post, BlockPos target) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        GuardPosts.Toggle result = GuardPosts.togglePoint(data, post, target, isStandable(level, target), clickFacing(player));
        Component message = switch (result) {
            case ADDED -> Component.translatable("civmod.scroll.point.guard_point", JobBlockSite.blockAt(level, post)
                    .map(block -> block.workPoints().size()).orElse(0), clickFacing(player).getName());
            case REMOVED -> Component.translatable("civmod.scroll.point.removed");
            case NO_POST -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_MANY -> Component.translatable("civmod.scroll.point.too_many_guard_points", GuardPosts.MAX_POINTS)
                    .withStyle(ChatFormatting.RED);
            case NOT_STANDABLE -> Component.translatable("civmod.scroll.point.guard_invalid").withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /** Bound to a Mortuary: a click on a block that is no container sets a grave spot, a second click removes it. */
    private static void toggleGraveSpot(ServerPlayer player, BlockPos mortuary, BlockPos target) {
        ServerLevel level = player.level();
        SettlementData data = SettlementData.get(level);
        Direction facing = clickFacing(player);
        GraveSpots.Toggle result = GraveSpots.toggle(data, mortuary, target, isStandable(level, target), facing);
        Component message = switch (result) {
            case ADDED -> Component.translatable("civmod.scroll.point.grave_spot", GraveSpots.openSpots(data, mortuary).size(), facing.getName());
            case REMOVED -> Component.translatable("civmod.scroll.point.removed");
            case NO_MORTUARY -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_MANY -> Component.translatable("civmod.scroll.point.too_many_grave_spots", GraveSpots.MAX_SPOTS).withStyle(ChatFormatting.RED);
            case NOT_STANDABLE -> Component.translatable("civmod.scroll.point.grave_invalid").withStyle(ChatFormatting.RED);
        };
        player.sendOverlayMessage(message);
    }

    /** Bound to a Stage: any block inside the settlement within reach of the Stage is its Sound center, a second click removes it. */
    private static void cycleSoundCenter(ServerPlayer player, BlockPos stage, BlockPos target) {
        JobAssignments.PointResult result = JobAssignments.cycleSoundCenter(SettlementData.get(player.level()), stage, target);
        Component message = switch (result) {
            case SOUND_CENTER -> Component.translatable("civmod.scroll.point.sound_center");
            case REMOVED -> Component.translatable("civmod.scroll.point.removed");
            case NO_JOB_BLOCK -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case OUTSIDE -> Component.translatable("civmod.scroll.point.outside").withStyle(ChatFormatting.RED);
            case TOO_FAR -> Component.translatable("civmod.scroll.point.sound_center_far", SettlementRules.MAX_SOUND_DISTANCE)
                    .withStyle(ChatFormatting.RED);
            case WORK, COLLECT, DROP_OFF, INVALID, TOO_MANY, STORAGE, STAND_SPOT, STORAGE_FULL, TOO_MANY_SPOTS, TAKEN ->
                    throw new IllegalStateException("Sound center result " + result);
        };
        player.sendOverlayMessage(message);
    }

    /**
     * @param level the level
     * @param pos   a position
     * @return whether a settler can stand on the block (sturdy top, two blocks of air above)
     */
    public static boolean isStandable(Level level, BlockPos pos) {
        return level.getBlockState(pos).isFaceSturdy(level, pos, Direction.UP)
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                && level.getBlockState(pos.above(2)).getCollisionShape(level, pos.above(2)).isEmpty();
    }

    /** Bound to a JobBlock, right-click a settler: opens the job picker if the settler may join the block. */
    private static void assign(ItemStack stack, ServerPlayer player, BlockPos jobBlock, Settler settler) {
        Optional<SettlementBlock> block = boundBlock(stack, player, jobBlock);
        if (block.isEmpty() || !mayAssign(player, jobBlock, settler)) {
            return;
        }
        JobAssignments.AssignResult result = JobAssignments.check(SettlementData.get(player.level()), jobBlock, settler.getUUID(),
                settler.getSettlementId());
        if (result != JobAssignments.AssignResult.OK) {
            player.sendOverlayMessage(message(result, block.get(), settler, block.get().jobType()));
            return;
        }
        JobPicker.open(player, block.get(), settler);
    }

    /**
     * Assigns the Job chosen in the job picker and tells the player the result.
     *
     * @param player   the player
     * @param jobBlock the JobBlock the scroll is bound to
     * @param settler  the settler
     * @param job      the chosen Job
     */
    static void assign(ServerPlayer player, BlockPos jobBlock, Settler settler, Job job) {
        if (!mayAssign(player, jobBlock, settler)) {
            return;
        }
        Optional<SettlementBlock> block = JobBlockSite.blockAt(player.level(), jobBlock);
        if (block.isEmpty()) {
            player.sendOverlayMessage(Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED));
            return;
        }
        JobAssignments.AssignResult result = SettlementWorld.assign(player.level(), jobBlock, settler, job);
        boolean full = result == JobAssignments.AssignResult.OCCUPIED || result == JobAssignments.AssignResult.FULL;
        // The Mission Board reports itself full without holders: nobody to replace, the error stays.
        if (full && !JobPlaces.holders(block.get(), job).isEmpty()) {
            JobPicker.openReplace(player, block.get(), settler, job);
            return;
        }
        player.sendOverlayMessage(message(result, block.get(), settler, job));
    }

    /**
     * Gives the settler an apprentice place for the Job chosen in the job picker and tells the player the result.
     *
     * @param player   the player
     * @param jobBlock the JobBlock the scroll is bound to
     * @param settler  the settler
     * @param job      the Job to learn
     */
    static void apprentice(ServerPlayer player, BlockPos jobBlock, Settler settler, Job job) {
        if (!mayAssign(player, jobBlock, settler)) {
            return;
        }
        Optional<SettlementBlock> block = JobBlockSite.blockAt(player.level(), jobBlock);
        if (block.isEmpty()) {
            player.sendOverlayMessage(Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED));
            return;
        }
        JobAssignments.AssignResult result = SettlementWorld.apprentice(player.level(), jobBlock, settler, job);
        player.sendOverlayMessage(result == JobAssignments.AssignResult.OK
                ? Component.translatable("civmod.auto_assign.apprentice", settler.getName(), job.displayName())
                : message(result, block.get(), settler, job));
    }

    /**
     * Replaces a holder of a full Job with the settler (replace window) and tells the player the result.
     *
     * @param player   the player
     * @param jobBlock the JobBlock the scroll is bound to
     * @param settler  the settler taking the place
     * @param job      the Job
     * @param holder   the UUID of the holder to replace
     */
    static void replace(ServerPlayer player, BlockPos jobBlock, Settler settler, Job job, UUID holder) {
        if (!mayAssign(player, jobBlock, settler)) {
            return;
        }
        Optional<SettlementBlock> block = JobBlockSite.blockAt(player.level(), jobBlock);
        if (block.isEmpty()) {
            player.sendOverlayMessage(Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED));
            return;
        }
        String holderName = JobPlaces.holders(block.get(), job).stream().filter(held -> held.id().equals(holder))
                .findFirst().map(SettlementBlock.Assignee::name).orElse("?");
        JobAssignments.AssignResult result = SettlementWorld.replace(player.level(), jobBlock, settler, job, holder);
        player.sendOverlayMessage(result == JobAssignments.AssignResult.OK
                ? Component.translatable("civmod.scroll.replaced", settler.getName(), holderName, job.displayName())
                : message(result, block.get(), settler, job));
    }

    /** An assignment changes the JobBlock and the settler: a stranger of either settlement is refused and told (spec #490). */
    private static boolean mayAssign(ServerPlayer player, BlockPos jobBlock, Settler settler) {
        ServerLevel level = player.level();
        return JobBlockAccess.mayChangeOrTell(level, jobBlock, player) && SettlerAccess.mayChangeOrTell(level, settler, player);
    }

    private static Component message(JobAssignments.AssignResult result, SettlementBlock block, Settler settler, Job job) {
        return switch (result) {
            case APPRENTICE_LEVEL -> Component.translatable("civmod.scroll.assign.apprentice_level", SettlementRules.FIRST_APPRENTICE_LEVEL)
                    .withStyle(ChatFormatting.RED);
            case APPRENTICE_FULL -> Component.translatable("civmod.scroll.assign.apprentice_full").withStyle(ChatFormatting.RED);
            case NO_MASTER -> Component.translatable("civmod.scroll.assign.no_master", job.displayName()).withStyle(ChatFormatting.RED);
            case NOTHING_TO_LEARN -> Component.translatable("civmod.scroll.assign.nothing_to_learn", settler.getName(), job.displayName())
                    .withStyle(ChatFormatting.RED);
            case OK -> Component.translatable("civmod.scroll.assigned", job.displayName(), settler.getName());
            case NO_JOB_BLOCK -> Component.translatable("civmod.scroll.binding_lost").withStyle(ChatFormatting.RED);
            case UNCONNECTED -> Component.translatable("civmod.scroll.assign.unconnected").withStyle(ChatFormatting.RED);
            case OCCUPIED -> Component.translatable("civmod.scroll.assign.occupied",
                    JobPlaces.holders(block, job).stream().findFirst().map(SettlementBlock.Assignee::name).orElse("?")).withStyle(ChatFormatting.RED);
            case FULL -> Component.translatable("civmod.scroll.assign.full", job.displayName(), JobPlaces.taken(block, job),
                    JobPlaces.places(block.jobType(), job, block.level())).withStyle(ChatFormatting.RED);
            case NOT_OFFERED -> Component.translatable("civmod.scroll.assign.not_offered", job.displayName()).withStyle(ChatFormatting.RED);
            case SAME_BLOCK -> Component.translatable("civmod.scroll.assign.same_block", settler.getName(),
                    block.assignee(settler.getUUID()).map(assignee -> assignee.job())
                            .or(() -> block.apprentice(settler.getUUID()).map(Apprentice::job))
                            .map(Job::displayName).orElse(Component.literal("?"))).withStyle(ChatFormatting.RED);
            case MISSION_JOB -> Component.translatable("civmod.scroll.assign.mission_job", settler.getName()).withStyle(ChatFormatting.RED);
            case GUARD_JOB -> Component.translatable("civmod.scroll.assign.guard_job", settler.getName()).withStyle(ChatFormatting.RED);
            case OTHER_SETTLEMENT -> Component.translatable("civmod.scroll.assign.other_settlement", settler.getName()).withStyle(ChatFormatting.RED);
            case NO_JOBS -> Component.translatable("civmod.scroll.assign.no_jobs", settler.getName()).withStyle(ChatFormatting.RED);
            case DUPLICATE -> Component.translatable("civmod.scroll.assign.duplicate", settler.getName(), job.displayName())
                    .withStyle(ChatFormatting.RED);
            case NOT_HOLDER -> Component.translatable("civmod.scroll.replace.not_holder", job.displayName()).withStyle(ChatFormatting.RED);
        };
    }

    /**
     * @param level   the level
     * @param pos     a position
     * @param jobType a job
     * @return whether the block is a valid work place for the job
     */
    public static boolean isValidWorkPlace(Level level, BlockPos pos, Job jobType) {
        return jobType.isValidWorkPlace(level, pos);
    }

    /**
     * @param level the level
     * @param block a JobBlock
     * @param pos   a position
     * @return the first Job the JobBlock offers at its level (its Base Job first, then its Specializations) for which the
     *         block at the position is a valid work place
     */
    public static Optional<Job> workPlaceJob(Level level, SettlementBlock block, BlockPos pos) {
        return JobPlaces.lines(block).stream().map(JobPlaces.Line::job).filter(job -> job.isValidWorkPlace(level, pos)).findFirst();
    }

    /**
     * @param level the level
     * @param pos   a position
     * @return whether the block exposes an item inventory
     */
    public static boolean isContainer(Level level, BlockPos pos) {
        return level.getCapability(Capabilities.Item.BLOCK, pos, null) != null;
    }
}
