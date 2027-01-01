package com.gilfort.civmod.mission;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;

/**
 * A datapack-defined upgrade of the Mission Board (vault {@code Systems/Mission Jobs.md}), loaded from
 * {@code data/<namespace>/civmod/board_upgrade/<name>.json} into the {@code civmod:board_upgrade} registry
 * ({@link BoardUpgrades}). A board that got it offers the missions naming it ({@link Mission#upgrade()}).
 *
 * @param item the item that installs it with a right click on the board
 */
public record BoardUpgrade(Holder<Item> item) {

    /** Data and network codec. */
    public static final Codec<BoardUpgrade> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Item.CODEC.fieldOf("item").forGetter(BoardUpgrade::item)
    ).apply(instance, BoardUpgrade::new));
}
