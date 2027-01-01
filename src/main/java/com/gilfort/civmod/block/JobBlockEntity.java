package com.gilfort.civmod.block;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.food.TavernDrinks;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.menu.JobBlockInfo;
import com.gilfort.civmod.menu.JobBlockMenu;
import com.gilfort.civmod.ownership.JobBlockAccess;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.registry.ModBlockEntityTypes;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.SlipOrders;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.item.WorldlyContainerWrapper;

/**
 * Block entity of a {@link JobBlock}: 27-slot storage (default drop-off), JobBlock level, a Clerk's Ledgers, upgrades and crafting
 * grid, and a client-visible copy of the settlement connection state. The settlement data itself is authoritative.
 * <p>
 * A Pantry has one slot more than its storage, the last one: the till with the emeralds of its visitors (vault
 * {@code Systems/NPC Population.md}). Nothing can be put into it. Players and hoppers take from it, and it drops with the block;
 * CivMod's stock does not see it ({@link #itemHandler}).
 */
public class JobBlockEntity extends BaseContainerBlockEntity implements WorldlyContainer {

    /** The shrine does not glow. */
    public static final int GLOW_NONE = 0;
    /** The shrine glows; a solid block above hides the beam, so only sparks rise. */
    public static final int GLOW_SPARKS = 1;
    /** The shrine glows and a beam rises like a beacon's. */
    public static final int GLOW_BEAM = 2;


    /** The most emeralds the till of a Pantry holds: one stack. */
    public static final int TILL_CAPACITY = Item.DEFAULT_MAX_STACK_SIZE;

    /** Number of storage slots. */
    public static final int SLOTS = 27;

    private NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private final StorageSlots storageSlots = new StorageSlots(this);
    private int jobLevel = SettlementRules.MIN_LEVEL;
    /** Ledgers used on a Clerk JobBlock (vault {@code Jobs/Clerk.md}); the settlement entry keeps a copy. */
    private int ledgers;
    /** The upgrades installed on a Mission Board. */
    private Set<Identifier> boardUpgrades = Set.of();
    private final EnumSet<ClerkUpgrade> upgrades = EnumSet.noneOf(ClerkUpgrade.class);
    private final CraftingGrid craftingGrid = new CraftingGrid(this::setChanged);
    private int settlementId = Settlement.NO_SETTLEMENT;
    private boolean connected = true;
    /** The shrine glow of a Center Block; client-visible, not saved. */
    private int glow = GLOW_NONE;
    /** The prop shown on the container ({@link JobProps}); {@code null} shows the standard prop of the Base Job. Saved and synced. */
    private @Nullable Identifier prop;

    /**
     * @param pos   the block position
     * @param state the block state
     */
    public JobBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.JOB_BLOCK.get(), pos, state);
        items = NonNullList.withSize(containerSlots(SettlementRules.MIN_LEVEL), ItemStack.EMPTY);
    }

    private boolean isPantry() {
        return getBlockState().getBlock() instanceof JobBlock jobBlock && SettlementRules.hasTill(jobBlock.getJobType());
    }

    /** All slots of the container at a level ({@link SettlementRules#containerSlots}). */
    private int containerSlots(int jobLevel) {
        return getBlockState().getBlock() instanceof JobBlock jobBlock ? SettlementRules.containerSlots(jobBlock.getJobType(), jobLevel) : SLOTS;
    }

    /** Adds the slots a level brings (a Pantry); slots are never taken away, so a downgrade loses no item. */
    private void growSlots() {
        int slots = containerSlots(jobLevel);
        if (slots > items.size()) {
            NonNullList<ItemStack> grown = NonNullList.withSize(slots, ItemStack.EMPTY);
            for (int slot = 0; slot < storageSize(); slot++) {
                grown.set(slot, items.get(slot));
            }
            // The till stays the last slot.
            tillSlot().ifPresent(till -> grown.set(slots - 1, items.get(till)));
            items = grown;
        }
    }

    /**
     * @return the number of storage slots, which are the first ones of the container
     */
    int storageSize() {
        return items.size() - (isPantry() ? 1 : 0);
    }

    /**
     * @return the slot of the till, empty for a JobBlock that is no Pantry
     */
    public OptionalInt tillSlot() {
        return isPantry() ? OptionalInt.of(items.size() - 1) : OptionalInt.empty();
    }

    private boolean isTill(int slot) {
        return tillSlot().equals(OptionalInt.of(slot));
    }

    /**
     * A visitor pays for its evening: the emeralds go into the till of a Pantry, and what does not fit is lost.
     *
     * @param emeralds the price
     */
    public void payIntoTill(int emeralds) {
        tillSlot().ifPresent(slot -> {
            int held = items.get(slot).getCount();
            int count = Math.min(held + emeralds, TILL_CAPACITY);
            if (count > held) {
                items.set(slot, new ItemStack(Items.EMERALD, count));
                setChanged();
            }
        });
    }

    /**
     * A Pantry takes food (what settlers may eat), the drinks of the Tavern and the empty bowls and bottles of both, by hand and by
     * hopper. Nothing goes into its till.
     */
    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return !isPantry() || !isTill(slot) && (SettlerFood.isEdible(stack) || TavernDrinks.is(stack) || SettlerFood.isEmptyContainer(stack));
    }

    /** A hopper below a Pantry empties the till first: behind the food it would never get to the emeralds of a stocked Pantry. */
    @Override
    public int[] getSlotsForFace(Direction side) {
        OptionalInt till = tillSlot();
        if (side != Direction.DOWN || till.isEmpty()) {
            return IntStream.range(0, getContainerSize()).toArray();
        }
        return IntStream.concat(IntStream.of(till.getAsInt()), IntStream.range(0, storageSize())).toArray();
    }

    @Override
    public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) {
        return canPlaceItem(slot, stack);
    }

    @Override
    public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) {
        return true;
    }

    /**
     * The item capability of the block. A Pantry asked without a side shows its storage only: that is how CivMod's stock, Delivery
     * Slips and Deliverymen ask, so the till is no stock. Asked from a side (hoppers and pipes) it shows the till too.
     *
     * @param side the side asked from, or {@code null}
     * @return the handler
     */
    public ResourceHandler<ItemResource> itemHandler(@Nullable Direction side) {
        if (!isPantry()) {
            return VanillaContainerWrapper.of(this);
        }
        return side == null ? VanillaContainerWrapper.of(storageSlots) : new WorldlyContainerWrapper(this, side);
    }

    /**
     * @return the JobBlock level
     */
    public int getJobLevel() {
        return jobLevel;
    }

    /**
     * Sets the level after an upgrade (the settlement entry is updated separately).
     *
     * @param jobLevel the new level
     */
    public void setJobLevel(int jobLevel) {
        this.jobLevel = SettlementRules.clampLevel(jobLevel);
        growSlots();
        setChanged();
        if (level != null) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    /**
     * @return the Ledgers used on this Clerk JobBlock (0 for any other JobBlock)
     */
    public int getLedgers() {
        return ledgers;
    }

    /**
     * Sets the Ledgers after one was used (the settlement entry is updated separately).
     *
     * @param ledgers the new count
     */
    void setLedgers(int ledgers) {
        this.ledgers = Math.clamp(ledgers, 0, SettlementRules.MAX_LEDGERS);
        setChanged();
    }

    /**
     * @return the upgrades installed on this Mission Board (empty for any other JobBlock)
     */
    Set<Identifier> getBoardUpgrades() {
        return boardUpgrades;
    }

    /**
     * Installs an upgrade on this Mission Board (the settlement entry is updated separately).
     *
     * @param upgrade the upgrade id
     * @return false if the board has it already
     */
    boolean addBoardUpgrade(Identifier upgrade) {
        if (boardUpgrades.contains(upgrade)) {
            return false;
        }
        Set<Identifier> added = new HashSet<>(boardUpgrades);
        added.add(upgrade);
        boardUpgrades = Set.copyOf(added);
        setChanged();
        return true;
    }

    /**
     * @param upgrade an upgrade
     * @return whether it was used on this Clerk JobBlock
     */
    public boolean hasUpgrade(ClerkUpgrade upgrade) {
        return upgrades.contains(upgrade);
    }

    /**
     * @return the upgrades used on this Clerk JobBlock (empty for any other JobBlock)
     */
    public Set<ClerkUpgrade> getUpgrades() {
        return Set.copyOf(upgrades);
    }

    /** Adds an upgrade; false if the block has it already. */
    boolean addUpgrade(ClerkUpgrade upgrade) {
        boolean added = upgrades.add(upgrade);
        if (added) {
            setChanged();
        }
        return added;
    }

    /**
     * @return the crafting grid of this Clerk JobBlock; used only with the Crafting Upgrade
     */
    public CraftingGrid craftingGrid() {
        return craftingGrid;
    }

    /**
     * @return the settlement id, {@link Settlement#NO_SETTLEMENT} if not registered yet
     */
    public int getSettlementId() {
        return settlementId;
    }

    /**
     * @return how the Center Block's shrine glows: {@link #GLOW_NONE}, {@link #GLOW_SPARKS} or {@link #GLOW_BEAM}
     */
    public int getGlow() {
        return glow;
    }

    /**
     * Sets the shrine glow and syncs it (not saved: the glow is recomputed every second).
     *
     * @param glow {@link #GLOW_NONE}, {@link #GLOW_SPARKS} (glowing under a solid block) or {@link #GLOW_BEAM}
     */
    public void setGlow(int glow) {
        if (this.glow == glow) {
            return;
        }
        this.glow = glow;
        if (level != null) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    /**
     * @return the prop shown on the container, or {@code null} for the standard prop of the Base Job
     */
    public @Nullable Identifier getProp() {
        return prop;
    }

    /**
     * Sets the prop and syncs it to the clients in range. Whether a model file for it exists is only known to the client.
     *
     * @param prop the prop id, or {@code null} to show the standard prop again
     */
    public void setProp(@Nullable Identifier prop) {
        if (Objects.equals(this.prop, prop)) {
            return;
        }
        this.prop = prop;
        setChanged();
        if (level != null) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    /**
     * @return whether the block is not connected to a settlement chain, also without a settlement
     */
    public boolean isUnconnected() {
        return !connected;
    }

    /**
     * Updates the client-visible settlement state and syncs it.
     *
     * @param settlementId the settlement id
     * @param connected    whether the block is connected
     */
    public void setSettlement(int settlementId, boolean connected) {
        if (this.settlementId == settlementId && this.connected == connected) {
            return;
        }
        this.settlementId = settlementId;
        this.connected = connected;
        setChanged();
        if (level != null) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output, items);
        output.putInt("job_level", jobLevel);
        output.putInt("ledgers", ledgers);
        output.store("clerk_upgrades", ClerkUpgrade.SET_CODEC, getUpgrades());
        output.store("board_upgrades", Identifier.CODEC.listOf(), boardUpgrades.stream().sorted().toList());
        ContainerHelper.saveAllItems(output.child("crafting_grid"), craftingGrid.getItems());
        output.putInt("settlement", settlementId);
        output.putBoolean("connected", connected);
        output.storeNullable("prop", Identifier.CODEC, prop);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        jobLevel = SettlementRules.clampLevel(input.getIntOr("job_level", SettlementRules.MIN_LEVEL));
        items = NonNullList.withSize(containerSlots(jobLevel), ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, items);
        ledgers = Math.clamp(input.getIntOr("ledgers", 0), 0, SettlementRules.MAX_LEDGERS);
        loadUpgrades(input.read("clerk_upgrades", ClerkUpgrade.SET_CODEC).orElse(Set.of()));
        boardUpgrades = Set.copyOf(input.read("board_upgrades", Identifier.CODEC.listOf()).orElse(List.of()));
        craftingGrid.getItems().clear();
        input.child("crafting_grid").ifPresent(grid -> ContainerHelper.loadAllItems(grid, craftingGrid.getItems()));
        settlementId = input.getIntOr("settlement", Settlement.NO_SETTLEMENT);
        connected = input.getBooleanOr("connected", true);
        glow = input.getIntOr("glow", GLOW_NONE);
        prop = input.read("prop", Identifier.CODEC).orElse(null);
    }

    private void loadUpgrades(Set<ClerkUpgrade> loaded) {
        upgrades.clear();
        upgrades.addAll(loaded);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("job_level", jobLevel);
        tag.putInt("settlement", settlementId);
        tag.putBoolean("connected", connected);
        tag.putInt("glow", glow);
        if (prop != null) {
            tag.putString("prop", prop.toString());
        }
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected void applyImplicitComponents(DataComponentGetter components) {
        super.applyImplicitComponents(components);
        jobLevel = SettlementRules.clampLevel(components.getOrDefault(ModDataComponents.JOB_LEVEL.get(), SettlementRules.MIN_LEVEL));
        growSlots();
        ledgers = Math.clamp(components.getOrDefault(ModDataComponents.LEDGERS.get(), 0), 0, SettlementRules.MAX_LEDGERS);
        loadUpgrades(components.getOrDefault(ModDataComponents.CLERK_UPGRADES.get(), Set.of()));
        boardUpgrades = components.getOrDefault(ModDataComponents.BOARD_UPGRADES.get(), Set.of());
        // A new JobBlock item puts its starter tool into the inventory; it is never collected back, so it is used up.
        Holder<Item> starterTool = components.get(ModDataComponents.STARTER_TOOL.get());
        if (starterTool != null) {
            addStarterTool(new ItemStack(starterTool));
        }
    }

    private void addStarterTool(ItemStack tool) {
        for (int slot = 0; slot < storageSize(); slot++) {
            if (items.get(slot).isEmpty()) {
                items.set(slot, tool);
                setChanged();
                return;
            }
        }
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        components.set(ModDataComponents.JOB_LEVEL.get(), jobLevel);
        // Without Ledgers the item stays plain, so it stacks with new Clerk JobBlocks.
        if (ledgers > 0) {
            components.set(ModDataComponents.LEDGERS.get(), ledgers);
        }
        if (!upgrades.isEmpty()) {
            components.set(ModDataComponents.CLERK_UPGRADES.get(), getUpgrades());
        }
        if (!boardUpgrades.isEmpty()) {
            components.set(ModDataComponents.BOARD_UPGRADES.get(), boardUpgrades);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        // The settlement may have changed while this chunk was unloaded (e.g. auto-connect); clients receive the
        // corrected state with the chunk data, so no block update is sent here.
        if (level instanceof ServerLevel serverLevel) {
            SettlementData.get(serverLevel).unsettledAt(worldPosition).ifPresent(block -> {
                settlementId = Settlement.NO_SETTLEMENT;
                connected = false;
                syncRegistered(serverLevel, block);
            });
            JobBlockSite.at(serverLevel, worldPosition).ifPresent(site -> {
                settlementId = site.settlement().id();
                connected = site.block().connected();
                syncRegistered(serverLevel, site.block());
            });
        }
    }

    /**
     * Placement registers with the default level, no Ledgers and no board upgrades before the block entity exists; this
     * syncs the real ones. Deferred: onLoad may run during chunk loading, where other blocks must not be touched.
     */
    private void syncRegistered(ServerLevel serverLevel, SettlementBlock registered) {
        if (registered.level() != jobLevel) {
            int target = jobLevel;
            serverLevel.getServer().execute(() -> SettlementWorld.setLevel(serverLevel, worldPosition, target));
        }
        if (registered.ledgers() != ledgers) {
            int target = ledgers;
            serverLevel.getServer().execute(() -> SettlementWorld.setLedgers(serverLevel, worldPosition, target));
        }
        if (!registered.boardUpgrades().equals(boardUpgrades)) {
            Set<Identifier> target = boardUpgrades;
            serverLevel.getServer().execute(() -> SettlementWorld.setBoardUpgrades(serverLevel, worldPosition, target));
        }
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel serverLevel) {
            // A Clerk's Delivery Slips drop before the block leaves the settlement.
            JobBlockSite.at(serverLevel, pos).ifPresent(site -> SlipOrders.dropOrders(serverLevel, site.settlement(), site.block()));
            SettlementWorld.remove(serverLevel, pos);
            Containers.dropContents(serverLevel, pos, craftingGrid);
        }
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level instanceof ServerLevel serverLevel) {
            ClerkStorage.forgetStock(serverLevel, this);
        }
    }

    @Override
    public int getContainerSize() {
        return items.size();
    }

    @Override
    protected NonNullList<ItemStack> getItems() {
        return items;
    }

    @Override
    protected void setItems(NonNullList<ItemStack> items) {
        this.items = items;
    }

    @Override
    protected Component getDefaultName() {
        return getBlockState().getBlock().getName();
    }

    /**
     * Sends the menu's info snapshot to the client on every way the menu opens: a click on the block, and also vanilla
     * opening it without CivMod's code (a player in spectator mode), which sends no other data.
     */
    @Override
    public void writeClientSideData(AbstractContainerMenu menu, net.minecraft.network.RegistryFriendlyByteBuf buffer) {
        if (menu instanceof com.gilfort.civmod.menu.JobBlockMenu jobBlockMenu) {
            JobBlockInfo.STREAM_CODEC.encode(buffer, jobBlockMenu.getInfo());
        }
    }

    @Override
    protected @Nullable AbstractContainerMenu createMenu(int containerId, Inventory inventory) {
        if (!(getBlockState().getBlock() instanceof JobBlock jobBlock)) {
            return null;
        }
        WindowAccess access = getLevel() instanceof ServerLevel serverLevel ? JobBlockAccess.of(serverLevel, getBlockPos(), inventory.player) : WindowAccess.FULL;
        return new JobBlockMenu(containerId, inventory, this, JobBlockInfo.of(jobBlock.getJobType(), jobLevel, access));
    }
}
