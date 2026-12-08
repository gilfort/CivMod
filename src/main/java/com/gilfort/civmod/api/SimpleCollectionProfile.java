package com.gilfort.civmod.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.job.BlockCountScan;
import com.gilfort.civmod.job.BlockSearch;
import com.gilfort.civmod.job.DropPoolProfile;
import com.gilfort.civmod.job.JobDrops;
import com.gilfort.civmod.job.PlantStates;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The common Resource Collection Job (vault {@code Systems/Resource Collection Jobs.md}): count the blocks of a tag
 * around the JobBlock, produce their drops. Built with {@link #builder}:
 *
 * <pre>{@code
 * Job.builder(JobCategory.RESOURCE_COLLECTION)
 *         .icon(() -> SAND_DIGGER_BLOCK.get())
 *         .profile(() -> SimpleCollectionProfile.builder(BlockTags.SAND)
 *                 .tool(ItemTags.SHOVELS, () -> Items.STONE_SHOVEL)
 *                 .whenNothingFound(BlockingReason.of("examplemod.blocked.no_sand").withIcon(Items.SAND))
 *                 .build())
 *         .build();
 * }</pre>
 * <p>
 * Behaviour:
 * <ul>
 * <li>Tool: the items of the {@code tool} tag; without {@code tool(...)} the Job works bare-handed (no tool wear, never
 * "No tool").</li>
 * <li>Work place: the nearest exposed block of the tag (a settler can stand next to or on top of it) within 20 blocks of
 * the JobBlock, or a block of the tag set with the Scroll of Assignment. The world is never changed.</li>
 * <li>Scan: every day, around the work place of the day, radius by JobBlock level (default 10 × level), 10 blocks up and
 * down; each block type of the tag is counted, types found fewer than {@code minimumCount} times are left out. Plants
 * count only when ripe (crops at full age, berry bushes with berries, ripe cocoa, cave vines with glow berries) and a
 * two-block plant once.</li>
 * <li>Roll: a counted state weighted by its count (so a found type by its count), then the drops of its loot table (an
 * age-2 berry bush gives what an age-2 bush drops) with the settler's tool (Silk Touch and Fortune apply). Types the tool cannot harvest are never rolled; types excluded at the JobBlock or
 * at their Max at the Home Clerk leave the roll. Every found type is a main resource.</li>
 * <li>Speed: the shared speed formula × {@code productivity} of the total count (default 1) × the Job's farm curve, if it
 * has one ({@link Job#farmCurve()}).</li>
 * <li>Nothing found: status "No resources", or with {@code whenNothingFound} status "Blocked" with that reason (also
 * when no work place is found).</li>
 * </ul>
 */
@ApiStatus.Experimental
public final class SimpleCollectionProfile implements DropPoolProfile {

    /** How far along x and z the work place search reaches from the JobBlock. */
    @ApiStatus.Internal
    public static final int AUTO_SEARCH_HORIZONTAL = 20;
    /** How far up and down the scan and the work place search reach. */
    private static final int HALF_HEIGHT = 10;

    private final TagKey<Block> blocks;
    private final @Nullable TagKey<Item> tool;
    private final @Nullable Supplier<? extends ItemLike> toolIcon;
    private final @Nullable IntUnaryOperator radius;
    private final int minimumCount;
    private final DoubleUnaryOperator productivity;
    private final Optional<BlockingReason> nothingFound;
    private final Optional<Identifier> dropPool;
    private final XpGain xp;

    private SimpleCollectionProfile(Builder builder) {
        this.blocks = builder.blocks;
        this.tool = builder.tool;
        this.toolIcon = builder.toolIcon;
        this.radius = builder.radius;
        this.minimumCount = builder.minimumCount;
        this.productivity = builder.productivity;
        this.nothingFound = Optional.ofNullable(builder.nothingFound);
        this.dropPool = Optional.ofNullable(builder.dropPool);
        this.xp = builder.xp;
    }

    @ApiStatus.Internal
    @Override
    public Optional<Identifier> dropPool() {
        return dropPool;
    }

    /** A block of the tag, or one an entry of the Job's drop pool drops from (in any state). */
    private boolean isBlock(BlockState state) {
        return state.is(blocks) || pool().names(state);
    }

    /**
     * @param blocks the blocks the Job scans and produces the drops of
     * @return a builder
     */
    public static Builder builder(TagKey<Block> blocks) {
        return new Builder(blocks);
    }

    @Override
    public boolean isTool(ItemStack stack) {
        return tool != null && stack.is(tool);
    }

    /** Without a tool: air (never shown, the Job never lacks a tool). */
    @Override
    public Item toolIcon() {
        return toolIcon == null ? Items.AIR : toolIcon.get().asItem();
    }

    @Override
    public boolean needsTool() {
        return tool != null;
    }

    @Override
    public boolean isWorkPlace(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && isBlock(level.getBlockState(pos));
    }

    @Override
    public boolean isAssignableWorkPlace(Level level, BlockPos pos) {
        return isBlock(level.getBlockState(pos));
    }

    @Override
    public @Nullable BlockPos autoSearch(ServerLevel level, BlockPos jobBlock) {
        return autoSearch(level, jobBlock, pos -> true);
    }

    @Override
    public @Nullable BlockPos autoSearch(ServerLevel level, BlockPos jobBlock, Predicate<BlockPos> free) {
        return BlockSearch.nearest(level, jobBlock, AUTO_SEARCH_HORIZONTAL, HALF_HEIGHT, this::isBlock,
                pos -> free.test(pos) && BlockSearch.isExposed(level, pos));
    }

    /** The work place of the day: a Specialization's work place, never another Job's work point. */
    @Override
    public BlockPos scanCenter(BlockPos jobBlock, List<BlockPos> workPoints, BlockPos workPlace) {
        return workPlace;
    }

    @Override
    public int scanRadius(int jobBlockLevel) {
        return radius == null ? DropPoolProfile.super.scanRadius(jobBlockLevel) : radius.applyAsInt(jobBlockLevel);
    }

    @Override
    public boolean rescanDaily() {
        return true;
    }

    @Override
    public SectionScan<? extends ScanResult> createScan(BlockPos center, int radius) {
        JobDrops.Pool pool = pool();
        return new BlockCountScan(center, radius, HALF_HEIGHT, state -> (state.is(blocks) && PlantStates.counts(state)) || pool.counts(state), minimumCount);
    }

    @Override
    public boolean needsResources() {
        return true;
    }

    @Override
    public Optional<BlockingReason> blockingReason(@Nullable ScanResult scan) {
        return scan == null || scan.isEmpty() ? nothingFound : Optional.empty();
    }

    @Override
    public double productivity(@Nullable ScanResult scan) {
        return productivity.applyAsDouble(counted(scan).total());
    }

    /** Every counted block. */
    @Override
    public int farmCount(@Nullable ScanResult scan) {
        return counted(scan).total();
    }

    /** The scan of this profile ({@link #createScan}), empty while none is done. */
    private static BlockCountScan.Result counted(@Nullable ScanResult scan) {
        return scan instanceof BlockCountScan.Result counted ? counted : BlockCountScan.Result.EMPTY;
    }

    /** The counted blocks whose counted state matches an innate recipe's block requirement (an age-3 berry bush). */
    @Override
    public int count(ScanResult scan, JobCraftingRecipe.Requirement requires) {
        return requires.block().isEmpty() ? 0 : counted(scan).matching(requires::matches);
    }

    @Override
    public Optional<Produced> produce(Context context) {
        return produce(context, JobDrops.Tools.NONE);
    }

    /**
     * The roll with the Job's drop pool: after the loot of the picked state (unless an entry replaces it) every entry of
     * that state rolls on its own; a type whose loot is replaced and whose entries are all at Max or miss their tool
     * leaves the roll.
     */
    @ApiStatus.Internal
    @Override
    public Optional<Produced> produce(Context context, JobDrops.Tools tools) {
        BlockCountScan.Result scan = counted(context.scan());
        List<Identifier> harvestable = scan.foundBlocks().stream().filter(type -> canObtain(context.tool(), type)).toList();
        if (harvestable.isEmpty()) {
            return Optional.empty();
        }
        Set<Identifier> leftOut = leftOut(context, harvestable);
        JobDrops.Pool pool = pool();
        List<Identifier> group = harvestable.stream()
                .filter(type -> !leftOut.contains(type) && !pool.exhausted(type, false, context.atMax(), tools)).toList();
        if (group.isEmpty()) {
            // Every type excluded or at Max: an empty roll still counts as work (EXP, tool wear).
            return Optional.of(new Produced(List.of(), context.tool()));
        }
        // Weighted by count per counted state: the roll gives the loot of the state it picks (an age-2 berry bush).
        BlockState state = scan.pick(Set.copyOf(group), context.level().getRandom());
        List<JobDrops.Drop> entries = pool.of(state);
        List<ItemStack> drops = new ArrayList<>();
        if (!JobDrops.replaces(entries)) {
            drops.addAll(Block.getDrops(state, context.level(), context.poi(), null, context.settler(), context.tool()));
        }
        drops.addAll(JobDrops.roll(context.level(), entries, context.tool(), context.atMax(), tools, new ItemStack(state.getBlock())));
        return Optional.of(new Produced(drops, context.tool(), xp));
    }

    /** The tool harvests the block, or an entry of the Job's drop pool drops from it. */
    @Override
    public boolean canObtain(ItemStack tool, Identifier block) {
        BlockState state = PlantStates.rolled(BuiltInRegistries.BLOCK.getValue(block));
        return !state.requiresCorrectToolForDrops() || (!tool.isEmpty() && tool.isCorrectToolForDrops(state)) || !pool().ofType(block, false).isEmpty();
    }

    /** The first item of the block's loot, and the results of the Job's drop pool entries for it. */
    @Override
    public Set<Item> droppedItems(ServerLevel level, BlockPos pos, Identifier type, ItemStack tool) {
        return pool().droppedItems(type, false, () -> Set.of(dropped(level, pos, type, tool)));
    }

    /** The first item of the block's loot with the tool. */
    @Override
    public Item dropped(ServerLevel level, BlockPos pos, Identifier type, ItemStack tool) {
        BlockState state = PlantStates.rolled(BuiltInRegistries.BLOCK.getValue(type));
        return Block.getDrops(state, level, pos, null, null, tool).stream().filter(stack -> !stack.isEmpty()).findFirst()
                .map(ItemStack::getItem).orElse(Items.AIR);
    }

    /**
     * Builds a {@link SimpleCollectionProfile}.
     */
    @ApiStatus.Experimental
    public static final class Builder {

        private final TagKey<Block> blocks;
        private @Nullable TagKey<Item> tool;
        private @Nullable Supplier<? extends ItemLike> toolIcon;
        private @Nullable IntUnaryOperator radius;
        private int minimumCount = 1;
        private DoubleUnaryOperator productivity = total -> 1.0;
        private XpGain xp = XpGain.NONE;
        private @Nullable BlockingReason nothingFound;
        private @Nullable Identifier dropPool;

        private Builder(TagKey<Block> blocks) {
            this.blocks = blocks;
        }

        /**
         * @param tool the items that count as the Job's tool; without a tool the Job works bare-handed (no tool wear,
         *             never "No tool")
         * @param icon the tool shown in the "no tool" thought bubble (its simplest usable form, usually the JobBlock's
         *             starter tool)
         * @return this builder
         */
        public Builder tool(TagKey<Item> tool, Supplier<? extends ItemLike> icon) {
            this.tool = tool;
            this.toolIcon = icon;
            return this;
        }

        /**
         * @param byJobBlockLevel the horizontal scan radius per JobBlock level (1–5); default 10 × level
         * @return this builder
         */
        public Builder radius(IntUnaryOperator byJobBlockLevel) {
            this.radius = byJobBlockLevel;
            return this;
        }


        /**
         * @param minimumCount how often a block type must be in the scan to count as found (default 1)
         * @return this builder
         */
        public Builder minimumCount(int minimumCount) {
            this.minimumCount = minimumCount;
            return this;
        }

        /**
         * @param byTotalCount the production speed factor by the total number of counted blocks (default 1)
         * @return this builder
         */
        public Builder productivity(DoubleUnaryOperator byTotalCount) {
            this.productivity = byTotalCount;
            return this;
        }

        /**
         * @param reason the reason the Job reports when no block of the tag is in reach (status "Blocked"); without
         *               one the Job shows "No work place" / "No resources"
         * @return this builder
         */
        public Builder whenNothingFound(BlockingReason reason) {
            this.nothingFound = reason;
            return this;
        }

        /**
         * CivMod's farming Jobs only: the profile takes the entries of the Job's NPC drop pool ({@link JobDrops}).
         *
         * @param job the Job id
         * @return this builder
         */
        @ApiStatus.Internal
        public Builder dropPool(Identifier job) {
            this.dropPool = job;
            return this;
        }

        /**
         * @param xp the XP of a roll that yields items (default none)
         * @return this builder
         */
        public Builder xp(XpGain xp) {
            this.xp = xp;
            return this;
        }

        /**
         * @return the profile
         */
        public SimpleCollectionProfile build() {
            return new SimpleCollectionProfile(this);
        }
    }
}
