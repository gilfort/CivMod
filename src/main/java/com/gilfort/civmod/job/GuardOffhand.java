package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The supply of the offhand gear of a Guard Job ({@link OffhandGear}): while a supply is due and the collect inventory has
 * some, the Guard takes it there ({@link GuardLoop}); while it has none, the Guard asks the Home Clerk for it, at most once an
 * in-game hour ({@link ToolNeeds#searchGear}). What else the slot held moves to the pockets; without a free pocket it stays,
 * and the Guard neither goes nor asks.
 */
final class GuardOffhand {

    private GuardOffhand() {
    }

    /**
     * Called at a decision. Looks for the gear in the collect inventory and asks for it when there is none.
     *
     * @param level   the level
     * @param settler the Guard
     * @param job     its Guard Job
     * @param site    the Guard Post
     * @param collect what it reaches at its collect inventory
     * @return whether its offhand gear waits there and it has room to take it
     */
    static boolean waits(ServerLevel level, Settler settler, SettlerJob job, JobBlockSite site, Stock collect) {
        Optional<OffhandGear> due = due(settler, job);
        if (due.isEmpty()) {
            return false;
        }
        OffhandGear gear = due.get();
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        return settler.getWork().toolNeeds().searchGear(job, level.getGameTime(),
                () -> SettlerTools.find(collect, gear.toAddTo(held)).isPresent(),
                () -> order(new ConsumableOrders.Worker(level, settler, job, site), gear));
    }

    /**
     * Takes the offhand gear into the offhand slot, if a supply is due and the stock has some. Once the slot is supplied, the
     * request for it ends.
     *
     * @param level   the level
     * @param settler the Guard
     * @param job     its Guard Job
     * @param stock   what it reaches at its collect inventory
     * @return whether it took any
     */
    static boolean take(ServerLevel level, Settler settler, SettlerJob job, Stock stock) {
        Optional<OffhandGear> due = due(settler, job);
        if (due.isEmpty()) {
            return false;
        }
        OffhandGear gear = due.get();
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        ItemStack filled = filled(stock, gear, held);
        if (filled.isEmpty() || ItemStack.matches(filled, held)) {
            return false;
        }
        if (!gear.fits().test(held)) {
            putAway(settler, held);
        }
        settler.getInventory().setItem(Settler.OFFHAND, filled);
        if (gear.missing(filled) == 0) {
            ToolOrders.cancel(level, settler.getUUID(), gear.kind());
        }
        return true;
    }

    /**
     * @param settler a settler
     * @param job     one of its Jobs
     * @return the item to show in a bubble while the Job's offhand gear is not in the slot at all
     */
    static Optional<Item> lacking(Settler settler, SettlerJob job) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        return GuardSpecializationProfile.of(job).offhandGear().filter(gear -> !gear.fits().test(held))
                .map(gear -> gear.ordered().get());
    }

    /**
     * One stack of the gear: what the slot holds of it, if any, and as much of what is missing as the stock gives, one item at
     * a time.
     */
    private static ItemStack filled(Stock stock, OffhandGear gear, ItemStack held) {
        ItemStack filled = gear.fits().test(held) ? held.copy() : ItemStack.EMPTY;
        int missing = gear.missing(held);
        for (int added = 0; added < missing; added++) {
            Predicate<ItemStack> next = gear.toAddTo(filled);
            ItemStack one = SettlerTools.find(stock, next).map(stock::takeOne).orElse(ItemStack.EMPTY);
            if (one.isEmpty()) {
                break;
            }
            if (filled.isEmpty()) {
                filled = one;
            } else {
                filled.grow(one.getCount());
            }
        }
        return filled;
    }

    private static void putAway(Settler settler, ItemStack held) {
        if (held.isEmpty()) {
            return;
        }
        ItemStack rest = settler.getWork().meals().addToPockets(held);
        if (!rest.isEmpty()) {
            throw new IllegalStateException("A pocket was free, yet " + rest + " from the offhand of " + settler + " did not fit");
        }
    }

    /**
     * Asks the Home Clerk for what is missing, or hands over what already waits there.
     *
     * @return whether some of it reached the collect inventory
     */
    private static boolean order(ConsumableOrders.Worker who, OffhandGear gear) {
        Optional<BlockPos> home = ToolOrders.supplyClerk(who.site());
        if (home.isEmpty()) {
            return false;
        }
        int missing = gear.missing(who.settler().getInventory().getItem(Settler.OFFHAND));
        return ConsumableOrders.fetch(who, ReservedFor.settler(who.settler().getUUID()), home.get(), new ConsumableOrders.Wanted(
                gear.kind(), List.of(ItemKey.of(gear.ordered().get())), missing, ConsumableOrders.Rest.AT_ONCE));
    }

    /** The gear of the Job, while a supply is due and what the slot holds instead has a free pocket to go to. */
    private static Optional<OffhandGear> due(Settler settler, SettlerJob job) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        return GuardSpecializationProfile.of(job).offhandGear().filter(gear -> gear.missing(held) > 0
                && (held.isEmpty() || gear.fits().test(held) || settler.getWork().meals().hasFreePocket()));
    }
}
