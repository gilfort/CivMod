package com.gilfort.civmod.block;

import java.util.Optional;

import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.registry.ModBlockEntityTypes;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * What a Gravestone holds (vault {@code Jobs/Undertaker.md}): the dead settler the Undertaker buried there, with its name, its saved
 * settler data and diary, the day of its death and how it died, but without its gear, which went to the drop-off of the Mortuary.
 * A Gravestone a player placed holds nobody.
 * <p>
 * The grave outlives its Mortuary and its settlement, so everything is kept here and not in the settlement; the record of the dead
 * only indexes it ({@link Burial}). The block does no work per tick and its item never carries the settler.
 */
public final class GravestoneBlockEntity extends BlockEntity {

    private static final String GRAVE_TAG = "grave";

    private Optional<FallenSettler> grave = Optional.empty();

    /**
     * @param pos   the position of the Gravestone
     * @param state its block state
     */
    public GravestoneBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntityTypes.GRAVESTONE.get(), pos, state);
    }

    /**
     * @return the dead settler the grave holds, empty for a Gravestone that holds nobody
     */
    public Optional<FallenSettler> grave() {
        return grave;
    }

    /**
     * Lets the Gravestone hold a dead settler.
     *
     * @param dead the dead settler, without its gear
     */
    public void hold(FallenSettler dead) {
        grave = Optional.of(dead);
        setChanged();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        grave.ifPresent(dead -> output.store(GRAVE_TAG, FallenSettler.CODEC, dead));
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        grave = input.read(GRAVE_TAG, FallenSettler.CODEC);
    }

    /** Breaking the stone, by a player or a command, loses the settler: it leaves the record of the dead. */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel serverLevel) {
            grave.ifPresent(dead -> Burial.graveEnded(serverLevel, dead));
        }
    }
}
