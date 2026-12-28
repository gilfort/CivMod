package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.Deliveries;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.Warehouses;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * Takes what the settlement made for a settler (vault {@code Systems/Needs.md}) from the Clerk where it waits to the
 * settler's collect inventory. The tool supply ({@link ToolOrders}), what a Job uses up ({@link ConsumableOrders}: the
 * Animal Farmer's food and the Doctor's stock) and the clothing supply ({@link ClothingOrders}) hand their requests over the
 * same way.
 */
final class HeldSupply {

    private HeldSupply() {
    }

    /**
     * What is held for a settler.
     *
     * @param level      the level
     * @param settlement the settlement
     * @param site       the JobBlock of the Job
     * @param job        the settler's Job there
     * @param me         who the stock is held for
     * @param kind       the things that are handed over: item and relevant components, so two potions can be two kinds
     * @param allowed    which stacks of that kind the settler takes
     */
    record Want(ServerLevel level, Settlement settlement, JobBlockSite site, SettlerJob job, ReservedFor me, Predicate<ItemKey> kind,
            Predicate<ItemStack> allowed) {
    }

    /** What became of the stock held for the settler. */
    enum Held {
        /** Nothing is held for it. */
        NOTHING,
        /** A delivery carries it, or it waits for one. */
        ON_ITS_WAY,
        /** It is free stock in the collect inventory now. */
        IN_COLLECT
    }

    /**
     * Stock held for the settler: at the collect inventory it is released to the settler. Elsewhere an input delivery
     * carries it and the Delivery task holds it from then on; where no Deliveryman serves the Clerk, the settler carries
     * it over to its collect inventory itself on this search (no walk is simulated), so it arrives in every mode.
     */
    static Held handOver(Want want) {
        Settlement settlement = want.settlement();
        for (Map.Entry<BlockPos, Map<ItemKey, Integer>> store : Holds.heldFor(settlement, want.me()).entrySet()) {
            Optional<Map.Entry<ItemKey, Integer>> found = store.getValue().entrySet().stream()
                    .filter(entry -> want.kind().test(entry.getKey()) && want.allowed().test(entry.getKey().toStack())).findFirst();
            if (found.isEmpty()) {
                continue;
            }
            BlockPos collect = want.site().collect();
            if (store.getKey().equals(collect)) {
                Holds.release(settlement, want.me(), want.kind());
                return Held.IN_COLLECT;
            }
            if (Warehouses.warehouseOf(settlement, store.getKey()).isEmpty()) {
                return carryYourself(want, store.getKey(), found.get().getKey(), found.get().getValue()) ? Held.IN_COLLECT : Held.ON_ITS_WAY;
            }
            UUID task = Deliveries.postInput(SettlementData.get(want.level()), settlement, store.getKey(), want.job().jobBlock(), collect,
                    Map.of(found.get().getKey(), found.get().getValue()), true, want.level().getGameTime());
            keptFor(want.me()).ifPresent(holder -> Deliveries.keepFor(SettlementData.get(want.level()), settlement, task, holder));
            Holds.handOver(settlement, want.me(), ReservedFor.delivery(task), want.kind());
            return Held.ON_ITS_WAY;
        }
        return Held.NOTHING;
    }

    /**
     * Holds one thing of the Clerk's free store for the settler.
     *
     * @param want      what is held for whom
     * @param clerk     the Clerk to take from
     * @param fits      which things in its store do
     * @param bestFirst which of them first
     * @param most      the most to hold
     * @return how many are held now
     */
    static int holdFromStore(Want want, BlockPos clerk, Predicate<ItemKey> fits, Comparator<ItemKey> bestFirst, int most) {
        Map<ItemKey, Integer> store = ClerkStorage.stock(want.level(), clerk, true).counts();
        Optional<ItemKey> best = store.keySet().stream().filter(fits).min(bestFirst);
        int count = best.map(key -> Math.min(store.get(key), most)).orElse(0);
        if (count > 0) {
            Holds.hold(want.settlement(), clerk, want.me(), best.get(), count);
        }
        return count;
    }

    /**
     * @return whether an input delivery carries something of the kind to the collect inventory of the Job already, for this
     *         holder ({@link #keptFor})
     */
    static boolean onItsWay(Want want) {
        return want.settlement().deliveries().stream().anyMatch(task -> !task.surplus() && task.jobBlock().equals(want.job().jobBlock())
                && task.input().filter(input -> input.to().equals(want.site().collect()) && input.keptFor().equals(keptFor(want.me()))
                        && input.items().keySet().stream().anyMatch(want.kind())).isPresent());
    }

    /**
     * A settler's luxury stays held for it on arrival: the collect inventory also holds what its Job uses up, such as gold
     * ingots and books. Tools and supplies are free stock there.
     */
    private static Optional<ReservedFor> keptFor(ReservedFor me) {
        return me.kind() == ReservedFor.Kind.LUXURY ? Optional.of(me) : Optional.empty();
    }

    /**
     * @return the open request of the settler for an item of the kind, if it asked for one
     */
    static Optional<Request> asked(Want want) {
        return want.settlement().requests().stream()
                .filter(request -> request.reservedFor().filter(want.me()::equals).isPresent() && want.kind().test(request.item())).findFirst();
    }

    /**
     * Self mode: the settler takes the held items out of the Clerk and puts them into its collect inventory. What does not
     * fit goes back and stays held, so the next search tries again.
     *
     * @return whether everything is in the collect inventory now
     */
    private static boolean carryYourself(Want want, BlockPos store, ItemKey item, int count) {
        // Released first: a stock hides what is held for someone else.
        Holds.release(want.settlement(), want.me(), want.kind());
        Stock from = ClerkStorage.stock(want.level(), store, true);
        Stock to = ClerkStorage.stock(want.level(), want.site().collect(), true);
        int left = 0;
        for (ItemStack stack : from.take(item, count)) {
            left += to.insert(stack).getCount();
        }
        if (left > 0) {
            from.insert(item.toStack(left));
            Holds.hold(want.settlement(), store, want.me(), item, left);
        }
        return left < count;
    }
}
