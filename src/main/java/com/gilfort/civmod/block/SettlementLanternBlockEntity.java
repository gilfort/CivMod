package com.gilfort.civmod.block;

import com.gilfort.civmod.registry.ModBlockEntityTypes;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * What a placed Settlement Lantern shows the client: whether it is connected, for the red X above it. The settlement data is
 * the record; this is its copy.
 */
public final class SettlementLanternBlockEntity extends BlockEntity {

    private static final String CONNECTED = "connected";

    private boolean connected = true;

    /**
     * @param pos   the position
     * @param state the block state
     */
    public SettlementLanternBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.SETTLEMENT_LANTERN.get(), pos, state);
    }

    /**
     * @return whether the lantern is not connected to a settlement chain, also without a settlement
     */
    public boolean isUnconnected() {
        return !connected;
    }

    /**
     * @param connected whether the lantern is connected
     */
    public void setConnected(boolean connected) {
        if (this.connected == connected) {
            return;
        }
        this.connected = connected;
        setChanged();
        if (level != null) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        // The chain may have changed while the chunk was unloaded; clients get the corrected state with the chunk data.
        if (level instanceof ServerLevel serverLevel) {
            SettlementData.get(serverLevel).extensionAt(worldPosition).ifPresent(extension -> connected = extension.connected());
        }
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel serverLevel) {
            SettlementWorld.removeLantern(serverLevel, pos);
        }
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putBoolean(CONNECTED, connected);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        connected = input.getBooleanOr(CONNECTED, true);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = super.getUpdateTag(registries);
        tag.putBoolean(CONNECTED, connected);
        return tag;
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
