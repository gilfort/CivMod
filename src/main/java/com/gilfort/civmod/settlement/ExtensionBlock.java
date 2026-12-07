package com.gilfort.civmod.settlement;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/**
 * An Extension Block as recorded by its settlement (vault {@code Systems/Settlement.md}): it widens the border and carries the
 * chain, and holds no job. The Settlement Lantern is the only one so far.
 */
public final class ExtensionBlock implements BorderBlock {

    /** Save codec. */
    static final Codec<ExtensionBlock> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(ExtensionBlock::pos),
            Codec.BOOL.fieldOf("connected").forGetter(ExtensionBlock::connected)
    ).apply(instance, ExtensionBlock::new));

    private final BlockPos pos;
    private boolean connected;

    ExtensionBlock(BlockPos pos, boolean connected) {
        this.pos = pos.immutable();
        this.connected = connected;
    }

    @Override
    public BlockPos pos() {
        return pos;
    }

    @Override
    public boolean connected() {
        return connected;
    }

    void setConnected(boolean connected) {
        this.connected = connected;
    }
}
