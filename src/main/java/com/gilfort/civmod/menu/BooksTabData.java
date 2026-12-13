package com.gilfort.civmod.menu;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.EnchanterNumbers;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.settlement.BookSwitch;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;

/**
 * What the "Books" tab of an Enchanter's JobBlock shows (vault {@code Jobs/Enchanter.md}): whether the book making is switched
 * on, and how many enchanted books the Home Clerk store holds against the number at which the Enchanter stops. The server
 * sends it while the window is open whenever it changed ({@link Sync}).
 *
 * @param on    whether the Enchanter makes books at this JobBlock
 * @param books how many enchanted books the Home Clerk store holds
 * @param cap   the number of enchanted books at which the Enchanter stops making more
 */
public record BooksTabData(boolean on, int books, int cap) {

    /** Before the first sync. */
    public static final BooksTabData EMPTY = new BooksTabData(true, 0, 0);

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, BooksTabData> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, BooksTabData::on,
            ByteBufCodecs.VAR_INT, BooksTabData::books,
            ByteBufCodecs.VAR_INT, BooksTabData::cap,
            BooksTabData::new);

    /**
     * @param level the level
     * @param pos   the JobBlock position
     * @return the current tab of that JobBlock; no books without a Home Clerk
     */
    public static BooksTabData of(ServerLevel level, BlockPos pos) {
        int books = JobBlockSite.blockAt(level, pos).flatMap(block -> block.homeClerk())
                .map(clerk -> ClerkStorage.stock(level, clerk, true).count(stack -> stack.is(Items.ENCHANTED_BOOK))).orElse(0);
        return new BooksTabData(BookSwitch.isOn(level, pos), books, EnchanterNumbers.currentBookCap());
    }

    /**
     * Server → client: the Books tab of the open menu changed.
     *
     * @param containerId the menu's container id
     * @param tab         the tab
     */
    public record Sync(int containerId, BooksTabData tab) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Sync> TYPE = new Type<>(CivMod.id("books_tab"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::containerId,
                BooksTabData.STREAM_CODEC, Sync::tab,
                Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }
}
