package com.gilfort.civmod.block;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.CraftingContainer;

/**
 * The 3 x 3 crafting grid of a Clerk JobBlock: what players leave in it stays with the block, saved with it, shared by everyone
 * with access and dropped when it breaks (vault {@code Jobs/Clerk.md}). It is apart from the block's own slots, so hoppers,
 * settlers and the storage count never see it.
 */
public final class CraftingGrid extends SimpleContainer implements CraftingContainer {

    /** Width and height of the grid. */
    public static final int SIDE = 3;
    /** Number of its slots. */
    public static final int SIZE = SIDE * SIDE;

    private final Runnable onChange;
    private int revision;

    CraftingGrid(Runnable onChange) {
        super(SIZE);
        this.onChange = onChange;
    }

    @Override
    public void setChanged() {
        super.setChanged();
        revision++;
        onChange.run();
    }

    /**
     * @return a number that changes with every change of the grid, so a viewer works out the result again only then
     */
    public int revision() {
        return revision;
    }

    @Override
    public int getWidth() {
        return SIDE;
    }

    @Override
    public int getHeight() {
        return SIDE;
    }
}
