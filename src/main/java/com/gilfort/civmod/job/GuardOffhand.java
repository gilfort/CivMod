package com.gilfort.civmod.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;

/**
 * The supply of the offhand gear of a Guard Job ({@link OffhandGear}): while a supply is due and the collect inventory has
 * some, the Guard takes it there ({@link GuardLoop}); while it has none, the Guard asks the Home Clerk for it, at most once an
 * in-game hour ({@link ToolNeeds#searchGear}). What else the slot held moves to the pockets; without a free pocket it stays,
 * and the Guard neither goes nor asks.
 * <p>
 * Special gear (tipped and spectral arrows) goes first: a trip takes it and puts the ordinary stack of the slot back into the
 * collect inventory. A special stack is used up before anything else comes into the slot.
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
        boolean special = gear.holdsSpecial(held);
        return settler.getWork().toolNeeds().searchGear(job, level.getGameTime(), gear.fits().test(held),
                () -> !special && SettlerTools.find(collect, gear.fits().and(gear.special())).isPresent()
                        || SettlerTools.find(collect, gear.toAddTo(held)).isPresent(),
                () -> !special && order(new ConsumableOrders.Worker(level, settler, job, site), gear));
    }

    /**
     * Takes the offhand gear into the offhand slot, if a supply is due and the stock has some. Once the slot is supplied, the
     * request for it ends; a weapon taken just before can be what makes it so (an Infinity bow).
     *
     * @param level   the level
     * @param settler the Guard
     * @param job     its Guard Job
     * @param stock   what it reaches at its collect inventory
     * @return whether it took any
     */
    static boolean take(ServerLevel level, Settler settler, SettlerJob job, Stock stock) {
        boolean took = due(settler, job).filter(gear -> fill(settler, gear, stock)).isPresent();
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        GuardSpecializationProfile.of(job).offhandSupply(settler.getWork(), job).filter(gear -> gear.missing(held) == 0)
                .ifPresent(gear -> ToolOrders.cancel(level, settler.getUUID(), gear.kind()));
        return took;
    }

    /** @return whether the slot got more of the gear, or better */
    private static boolean fill(Settler settler, OffhandGear gear, Stock stock) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        ItemStack filled = swapForSpecial(stock, gear, held).orElseGet(() -> toppedUp(stock, gear, held));
        if (filled.isEmpty() || ItemStack.matches(filled, held)) {
            return false;
        }
        if (!gear.fits().test(held)) {
            putAway(settler, held);
        }
        settler.getInventory().setItem(Settler.OFFHAND, filled);
        return true;
    }

    /**
     * A Guard without its offhand gear works on, so no status says so: this adds the bubble that does. A shield shares the bubble
     * of a missing weapon, which keeps it if it is on already; arrows have a bubble of their own.
     *
     * @param settler a settler
     * @param job     one of its Jobs
     * @param on      the problem bubbles that are on, with their icons
     */
    static void addBubble(Settler settler, SettlerJob job, Map<ThoughtBubble, Item> on) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        GuardSpecializationProfile.of(job).offhandGear().filter(gear -> !gear.fits().test(held))
                .ifPresent(gear -> on.putIfAbsent(gear.bubble(), gear.ordered().get()));
    }

    /**
     * A stack of special gear for the slot. The gear the slot held goes back into the stock; where it does not fit, nothing
     * changes.
     *
     * @return the stack, empty if the slot holds special gear already, the stock has none or the old gear has no room
     */
    private static Optional<ItemStack> swapForSpecial(Stock stock, OffhandGear gear, ItemStack held) {
        if (gear.holdsSpecial(held)) {
            return Optional.empty();
        }
        ItemStack special = takeStack(stock, gear.fits().and(gear.special()), gear.amounts().fillTo());
        if (special.isEmpty()) {
            return Optional.empty();
        }
        if (gear.fits().test(held)) {
            if (stock.fits(held) < held.getCount()) {
                stock.insert(special);
                return Optional.empty();
            }
            stock.insert(held);
        }
        return Optional.of(special);
    }

    /** One stack of the gear: what the slot holds of it, if any, and as much of what is missing as the stock gives. */
    private static ItemStack toppedUp(Stock stock, OffhandGear gear, ItemStack held) {
        ItemStack more = takeStack(stock, gear.toAddTo(held), gear.missing(held));
        if (!gear.fits().test(held)) {
            return more;
        }
        ItemStack filled = held.copy();
        filled.grow(more.getCount());
        return filled;
    }

    /**
     * @return up to {@code most} items out of the stock, all alike, of the kind {@link SettlerTools#find} comes to first
     */
    private static ItemStack takeStack(Stock stock, Predicate<ItemStack> kind, int most) {
        return SettlerTools.find(stock, kind).map(slot -> stock.contents().get(slot))
                .map(one -> stock.take(ItemResource.of(one), Math.min(most, one.getMaxStackSize())))
                .orElse(ItemStack.EMPTY);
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
                gear.orderable(), List.of(ItemKey.of(gear.ordered().get())), missing, ConsumableOrders.Rest.AT_ONCE, ConsumableOrders.Stacks.ANY));
    }

    /** The gear of the Job, while a supply is due and what the slot holds instead has a free pocket to go to. */
    private static Optional<OffhandGear> due(Settler settler, SettlerJob job) {
        ItemStack held = settler.getInventory().getItem(Settler.OFFHAND);
        return GuardSpecializationProfile.of(job).offhandSupply(settler.getWork(), job).filter(gear -> gear.missing(held) > 0
                && (held.isEmpty() || gear.fits().test(held) || settler.getWork().meals().hasFreePocket()));
    }
}
