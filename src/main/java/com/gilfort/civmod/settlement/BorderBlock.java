package com.gilfort.civmod.settlement;

import net.minecraft.core.BlockPos;

/**
 * A block that carries a settlement's chain (vault {@code Systems/Settlement.md}): a JobBlock or an Extension Block. While it
 * is connected, the circle of its join radius ({@link SettlementRules#joinRadius(BorderBlock)}) is part of the border.
 */
public sealed interface BorderBlock permits SettlementBlock, ExtensionBlock {

    /**
     * @return where it stands
     */
    BlockPos pos();

    /**
     * @return whether it is chained to a Center Block
     */
    boolean connected();
}
