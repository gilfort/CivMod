package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The Gravestones of an Undertaker (vault {@code Jobs/Undertaker.md}): a stock of {@code gravestone_stock} (2 by default) in the
 * storage the Undertaker takes its supplies from, the Mortuary's own unless another collect inventory is set. The Gravestones are
 * fetched through the Home Clerk like the Doctor's stock ({@link ConsumableOrders}), and only while the Clerk's switch "Auto supply"
 * is on. They are asked for as soon as fewer than the stock are there, not at half of it as the Doctor does: with a stock of 2 that
 * would leave the Undertaker without a stone after every burial.
 * <p>
 * The Undertaker never asks for a Totem: whatever lies in its storage, however it came there, is what it revives with.
 */
final class UndertakerSupply {

    private static final ItemKey GRAVESTONE = ItemKey.of(ModItems.GRAVESTONE.get());

    private UndertakerSupply() {
    }

    /**
     * Keeps the stock of Gravestones up: what a producer made for the Undertaker or lies in the Home Clerk's store is taken over,
     * the rest is asked for, and an order ends once the stock is full.
     *
     * @param who the Undertaker and its Job
     */
    static void fill(ConsumableOrders.Worker who) {
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        BlockPos collect = who.site().collect();
        // An unloaded inventory reads as empty: nothing may be ordered for that.
        if (home.isEmpty() || !who.level().isLoaded(collect) || !who.level().isLoaded(home.get())) {
            return;
        }
        int most = UndertakerNumbers.of(who.job().jobType()).gravestoneStockOrDefault();
        int there = count(who.level(), who.site());
        ReservedFor me = ReservedFor.settler(who.settler().getUUID());
        if (there >= most) {
            ToolOrders.cancel(who.level(), who.settler().getUUID(), UndertakerSupply::isGravestone);
        } else {
            ConsumableOrders.fetch(who, me, home.get(),
                    new ConsumableOrders.Wanted(UndertakerSupply::isGravestone, List.of(GRAVESTONE), most - there, ConsumableOrders.Rest.AT_ONCE,
                            ConsumableOrders.Stacks.ANY));
        }
    }

    /**
     * @param level the level
     * @param site  a Mortuary
     * @return how many Gravestones lie in its storage; a storage in an unloaded chunk reads as empty
     */
    static int count(ServerLevel level, JobBlockSite site) {
        return storage(level, site).count(GRAVESTONE);
    }

    /**
     * Takes one Gravestone out of the storage.
     *
     * @param level the level
     * @param site  a Mortuary
     * @return whether there was one
     */
    static boolean take(ServerLevel level, JobBlockSite site) {
        return !storage(level, site).take(GRAVESTONE, 1).isEmpty();
    }

    /**
     * @param key a thing
     * @return whether it is a Gravestone
     */
    static boolean isGravestone(ItemKey key) {
        return key.equals(GRAVESTONE);
    }

    private static Stock storage(ServerLevel level, JobBlockSite site) {
        return ClerkStorage.stock(level, site.collect(), true);
    }
}
