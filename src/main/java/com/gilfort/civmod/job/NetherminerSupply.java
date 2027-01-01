package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * The Fire Resistance potions of a Netherminer (vault {@code Jobs/Netherminer.md}): it carries up to {@value #CARRIED} in
 * its pockets, taken from the collect inventory. With none there they are fetched through the Home Clerk like the
 * Undertaker's Gravestones ({@link ConsumableOrders}), while the Clerk's switch "Auto supply" is on. It never waits for
 * them.
 */
final class NetherminerSupply {

    /** How many potions a settler carries at most. */
    static final int CARRIED = 3;

    private NetherminerSupply() {
    }

    /**
     * Asks for the potions the settler lacks while the collect inventory has none, and takes over what lies in the Home
     * Clerk's store. An order ends once the settler carries all it can.
     *
     * @param who the Netherminer and its Job
     */
    static void order(ConsumableOrders.Worker who) {
        int missing = CARRIED - carried(who.settler());
        if (missing <= 0) {
            ToolOrders.cancel(who.level(), who.settler().getUUID(), NetherminerSupply::isPotion);
            return;
        }
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        BlockPos collect = who.site().collect();
        // An unloaded inventory reads as empty: nothing may be ordered for that.
        if (home.isEmpty() || !who.level().isLoaded(collect) || !who.level().isLoaded(home.get())
                || first(ClerkStorage.stock(who.level(), collect, true)).isPresent()) {
            return;
        }
        ConsumableOrders.fetch(who, ReservedFor.settler(who.settler().getUUID()), home.get(), new ConsumableOrders.Wanted(
                NetherminerSupply::isPotion, potions(), missing, ConsumableOrders.Rest.AT_ONCE, ConsumableOrders.Stacks.ANY));
    }

    /**
     * @param settler the settler
     * @param collect its collect inventory
     * @return whether a potion is there that the settler has room and use for
     */
    static boolean canTake(Settler settler, Stock collect) {
        return carried(settler) < CARRIED && emptyPocket(settler).isPresent() && first(collect).isPresent();
    }

    /**
     * Takes potions out of the collect inventory into free pockets until the settler carries {@value #CARRIED}.
     *
     * @param settler the settler standing at its collect inventory
     * @param collect that inventory
     * @return whether it took one
     */
    static boolean take(Settler settler, Stock collect) {
        boolean taken = false;
        while (canTake(settler, collect)) {
            List<ItemStack> potion = collect.take(first(collect).orElseThrow(), 1);
            if (potion.isEmpty()) {
                break;
            }
            settler.getInventory().setItem(emptyPocket(settler).orElseThrow(), potion.getFirst());
            taken = true;
        }
        return taken;
    }

    /**
     * @param key a thing
     * @return whether it is a potion that holds off hits behind the portal
     */
    static boolean isPotion(ItemKey key) {
        return FireWard.of(key.toStack(), 0L).isPresent();
    }

    private static Optional<ItemKey> first(Stock stock) {
        return stock.counts().keySet().stream().filter(NetherminerSupply::isPotion).findFirst();
    }

    /** What is asked for, vanilla's plain potion before the longer ones (the order of the registry). */
    private static List<ItemKey> potions() {
        return BuiltInRegistries.POTION.listElements()
                .map(potion -> ItemKey.of(PotionContents.createItemStack(Items.POTION, potion)))
                .filter(NetherminerSupply::isPotion).toList();
    }

    private static int carried(Settler settler) {
        Container inventory = settler.getInventory();
        int carried = 0;
        for (int slot = Settler.POCKETS_START; slot < Settler.POCKETS_START + Settler.POCKETS_SIZE; slot++) {
            if (FireWard.of(inventory.getItem(slot), 0L).isPresent()) {
                carried += inventory.getItem(slot).getCount();
            }
        }
        return carried;
    }

    private static Optional<Integer> emptyPocket(Settler settler) {
        for (int slot = Settler.POCKETS_START; slot < Settler.POCKETS_START + Settler.POCKETS_SIZE; slot++) {
            if (settler.getInventory().getItem(slot).isEmpty()) {
                return Optional.of(slot);
            }
        }
        return Optional.empty();
    }
}
