package com.gilfort.civmod.block;

import java.util.Optional;

import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Memorial;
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
 * <p>
 * When the window of the grave is over the stone keeps only a {@link Memorial}, with the name, the day and the cause of the death and
 * the diary, and lets go of the rest of the settler. A stone saved with the whole settler past its window turns into a memorial the
 * first time it is read.
 */
public final class GravestoneBlockEntity extends BlockEntity {

    private static final String GRAVE_TAG = "grave";
    private static final String MORTUARY_TAG = "mortuary";
    private static final String MEMORIAL_TAG = "memorial";

    private Optional<FallenSettler> grave = Optional.empty();
    private Optional<Memorial> memorial = Optional.empty();
    private Optional<BlockPos> mortuary = Optional.empty();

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
     * @return what the stone keeps of a settler whose window is over; empty while it holds a settler and for a Gravestone that holds
     *         nobody
     */
    public Optional<Memorial> memorial() {
        return memorial;
    }

    /**
     * @return the JobBlock of the Mortuary whose Undertaker buried the settler, empty for a Gravestone that holds nobody; the Mortuary
     *         may be gone by now
     */
    public Optional<BlockPos> mortuary() {
        return mortuary;
    }

    /**
     * Lets the Gravestone hold a dead settler.
     *
     * @param dead     the dead settler, without its gear
     * @param mortuary the Mortuary whose Undertaker buried it; the spot of the grave goes back to it when the settler is revived
     */
    public void hold(FallenSettler dead, BlockPos mortuary) {
        grave = Optional.of(dead);
        this.mortuary = Optional.of(mortuary.immutable());
        setChanged();
    }

    /**
     * The window of the grave is over: the stone keeps the memorial and lets go of the settler and of its Mortuary.
     *
     * @param kept what the memorial keeps
     */
    public void keepAsMemorial(Memorial kept) {
        memorial = Optional.of(kept);
        grave = Optional.empty();
        mortuary = Optional.empty();
        setChanged();
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        grave.ifPresent(dead -> output.store(GRAVE_TAG, FallenSettler.CODEC, dead));
        mortuary.ifPresent(at -> output.store(MORTUARY_TAG, BlockPos.CODEC, at));
        memorial.ifPresent(kept -> output.store(MEMORIAL_TAG, Memorial.CODEC, kept));
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        grave = input.read(GRAVE_TAG, FallenSettler.CODEC);
        mortuary = input.read(MORTUARY_TAG, BlockPos.CODEC);
        memorial = input.read(MEMORIAL_TAG, Memorial.CODEC);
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
