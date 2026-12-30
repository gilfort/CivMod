package com.gilfort.civmod.block;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.gilfort.civmod.registry.ModItems;
import com.mojang.serialization.Codec;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * An upgrade used on a Clerk JobBlock that unlocks part of its storage terminal (vault {@code Jobs/Clerk.md}): once per block,
 * used up, kept by the block item. A new upgrade is one constant here, its item and its texts.
 */
public enum ClerkUpgrade implements StringRepresentable {
    /** The 3 x 3 crafting grid of the Storage tab. */
    CRAFTING(() -> ModItems.CRAFTING_UPGRADE.get()),
    /** The recipe tab of the Clerk's window: the patterns of the settlement's producing JobBlocks. */
    RECIPE(() -> ModItems.RECIPE_UPGRADE.get());

    private static final Codec<ClerkUpgrade> CODEC = StringRepresentable.fromEnum(ClerkUpgrade::values);
    private static final StreamCodec<ByteBuf, ClerkUpgrade> STREAM_CODEC = ByteBufCodecs.idMapper(index -> values()[index], ClerkUpgrade::ordinal);

    /** The codec of the upgrades of one block, in saved data and on the block item. */
    public static final Codec<Set<ClerkUpgrade>> SET_CODEC = CODEC.listOf().xmap(Set::copyOf, List::copyOf);

    /** The network codec of the upgrades of one block. */
    public static final StreamCodec<ByteBuf, Set<ClerkUpgrade>> SET_STREAM_CODEC = STREAM_CODEC.apply(ByteBufCodecs.list(values().length))
            .map(Set::copyOf, List::copyOf);

    private final Supplier<Item> item;

    ClerkUpgrade(Supplier<Item> item) {
        this.item = item;
    }

    /**
     * @return the item that adds this upgrade
     */
    public Item item() {
        return item.get();
    }

    /**
     * @param stack a stack
     * @return the upgrade the stack adds, empty if it is no Clerk upgrade
     */
    public static Optional<ClerkUpgrade> of(ItemStack stack) {
        for (ClerkUpgrade upgrade : values()) {
            if (stack.is(upgrade.item())) {
                return Optional.of(upgrade);
            }
        }
        return Optional.empty();
    }

    @Override
    public String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
