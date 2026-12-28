package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;

import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Producers;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Holds;
import com.gilfort.civmod.settlement.Requests;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The luxury supply (vault {@code Systems/Needs.md}, decisions of 2026-12-28): a settler whose score is below what its tier asks gets
 * items for its luxury slots through its Home Clerk, the way it gets a tool ({@link ToolOrders}). It takes one item of each group it
 * lacks, in the groups' fetch order, and only until the score is reached or its possessions give their most. What the Home
 * Clerk's store holds is held for the settler, carried to its collect inventory ({@link HeldSupply}) and goes into a slot from
 * there; what else lies in the collect inventory stays, because the Job may use it up. The rest is ordered: a group a producer of
 * the settlement can make first. What is asked for and no longer needed is withdrawn.
 * <p>
 * The check runs inside the need check, at most once an in-game hour, so it adds no polling. The Clerk's switch "Auto supply" turns it
 * off. Requests and held stock go by their own holder ({@link ReservedFor#luxury}).
 */
final class LuxuryOrders {

    /** The settler time the next check may run (not saved). */
    private long searchAfter = Long.MIN_VALUE;

    /**
     * The supply step of the need check, in live play and in catch-up.
     *
     * @param level   the level
     * @param settler the settler
     * @param day     the day of the check
     * @param dayTime the day time of the check
     * @param tier    the settler's need tier
     */
    void step(ServerLevel level, Settler settler, long day, long dayTime, int tier) {
        long time = day * DayClock.DAY_TICKS + dayTime;
        if (time < searchAfter) {
            return;
        }
        searchAfter = time + DayClock.HOUR_TICKS;
        ClothingOrders.place(level, settler).ifPresent(place -> new Round(level, settler, place, tier, dayTime).run());
    }

    /**
     * Ends everything the luxury supply asked for and holds for a settler.
     *
     * @param level   the level
     * @param settler the settler
     */
    static void cancel(ServerLevel level, UUID settler) {
        ToolOrders.cancel(level, ReservedFor.luxury(settler), request -> true, key -> true);
    }

    /** One check of one settler. */
    private static final class Round {

        private final ServerLevel level;
        private final Settler settler;
        private final ClothingOrders.Place place;
        private final int tier;
        private final long dayTime;
        private final LuxuryRules rules = LuxuryRules.get();
        private final Settlement settlement;
        private final ReservedFor me;
        /** The groups something is on its way for or asked for, with the points each will give. */
        private final Map<String, Integer> coming = new LinkedHashMap<>();

        Round(ServerLevel level, Settler settler, ClothingOrders.Place place, int tier, long dayTime) {
            this.level = level;
            this.settler = settler;
            this.place = place;
            this.tier = tier;
            this.dayTime = dayTime;
            this.settlement = place.site().settlement();
            this.me = ReservedFor.luxury(settler.getUUID());
        }

        void run() {
            Set<UUID> kept = Set.of();
            if (!enough()) {
                takeFromStore();
                kept = order();
            }
            // What is not part of the plan any more ends: the slots were filled otherwise, or the home got better.
            Set<UUID> stay = kept;
            ToolOrders.cancel(level, me, request -> !stay.contains(request.id()),
                    key -> rules.groupOf(key.toStack()).filter(coming::containsKey).isEmpty());
        }

        /** Whether the score reaches the tier's threshold with what is owned and coming, or the possessions give their most. */
        private boolean enough() {
            Luxury luxury = settler.getWork().luxury();
            int points = luxury.possessions() + coming.values().stream().mapToInt(Integer::intValue).sum();
            return points >= rules.possessionsCap() || luxury.withPossessions(points).score(rules) >= rules.threshold(tier);
        }

        /** Whether another group is needed and there is a slot left for it. */
        private boolean wantsMore() {
            return !enough() && coming.size() < emptySlots().count();
        }

        private IntStream emptySlots() {
            Container inventory = settler.getInventory();
            return LuxuryPossessions.slots().filter(slot -> inventory.getItem(slot).isEmpty());
        }

        /** The groups that lie in no luxury slot and are not coming yet, in their fetch order. */
        private List<String> lacking() {
            Set<String> owned = LuxuryPossessions.owned(settler.getInventory(), rules);
            return rules.fetchOrder().stream().filter(group -> !owned.contains(group) && !coming.containsKey(group)).toList();
        }

        private Predicate<ItemKey> kind(String group) {
            return key -> {
                ItemStack stack = key.toStack();
                return stack.is(LuxuryPossessions.GOODS) && rules.groupOf(stack).filter(group::equals).isPresent();
            };
        }

        private HeldSupply.Want want(String group) {
            return new HeldSupply.Want(level, settlement, place.site(), place.job(), me, kind(group), stack -> true);
        }

        /** Moves one of the item that was held for the settler from the collect inventory into an empty luxury slot. */
        private boolean take(ItemKey item) {
            Stock stock = ClerkStorage.stock(level, place.site().collect(), dayTime, true);
            List<ItemStack> contents = stock.contents();
            for (int i = 0; i < contents.size(); i++) {
                if (!contents.get(i).isEmpty() && ItemKey.of(contents.get(i)).equals(item)) {
                    ItemStack taken = stock.takeOne(i);
                    if (!taken.isEmpty()) {
                        settler.getInventory().setItem(emptySlots().findFirst().orElseThrow(), taken);
                        return true;
                    }
                }
            }
            return false;
        }

        /** What is held or carried already counts first, then what lies in the store is held. */
        private void takeFromStore() {
            for (String group : lacking()) {
                if (wantsMore()) {
                    handOver(group);
                }
            }
            for (String group : lacking()) {
                if (wantsMore() && HeldSupply.holdFromStore(want(group), place.home(), kind(group), byItemOrder(group), 1) > 0) {
                    handOver(group);
                }
            }
        }

        /** Hands on what is held for the group; what is on its way or being made counts as coming. */
        private void handOver(String group) {
            HeldSupply.Want want = want(group);
            // Read before the hand-over releases it.
            Optional<ItemKey> mine = Holds.heldFor(settlement, me).values().stream().flatMap(items -> items.keySet().stream())
                    .filter(kind(group)).findFirst();
            HeldSupply.Held held = HeldSupply.handOver(want);
            if (held == HeldSupply.Held.IN_COLLECT && mine.filter(this::take).isPresent()) {
                return;
            }
            if (held != HeldSupply.Held.NOTHING || HeldSupply.onItsWay(want)
                    || HeldSupply.asked(want).filter(request -> request.crafting() > 0).isPresent()) {
                plan(group);
            }
        }

        private void plan(String group) {
            coming.put(group, rules.possessions().get(group).points());
        }

        /**
         * What to order for one group.
         *
         * @param group the group
         * @param asked the open request for it
         * @param item  the item to ask for
         * @param rank  which group goes first
         */
        private record Order(String group, Optional<Request> asked, ItemKey item, Rank rank) {
        }

        /** How urgent the order of a group is, the most urgent first. */
        private enum Rank {
            /** An open request that is being worked towards. */
            UNDER_WAY,
            /** A group somebody can make. */
            MAKEABLE,
            /** An open request that waits. */
            WAITING,
            /** Any other group. */
            OTHER
        }

        /**
         * Orders one item for each group still needed, a group somebody can make first.
         *
         * @return the ids of the requests that stay
         */
        private Set<UUID> order() {
            List<Order> orders = new ArrayList<>(lacking().stream().flatMap(group -> orderOf(group).stream()).toList());
            // Stable: groups of one rank stay in their fetch order.
            orders.sort(Comparator.comparing(Order::rank));
            SettlementData data = SettlementData.get(level);
            Set<UUID> kept = settlement.requests().stream()
                    // What a producer works on for a group that is coming stays; any other request for such a group is not needed.
                    .filter(request -> request.reservedFor().filter(me::equals).isPresent() && request.crafting() > 0
                            && rules.groupOf(request.item().toStack()).filter(coming::containsKey).isPresent())
                    .map(Request::id).collect(Collectors.toCollection(HashSet::new));
            for (Order order : orders) {
                if (!wantsMore()) {
                    break;
                }
                plan(order.group());
                Optional<Request> open = order.asked().filter(request -> request.item().equals(order.item()));
                kept.add(open.map(Request::id)
                        .orElseGet(() -> Requests.postReserved(data, settlement, order.item(), 1, place.home(), me).id()));
            }
            return kept;
        }

        /**
         * The order of a group, like a tool's: an item a producer can make, else the group's first. Groups are ordered by their
         * {@link Rank}, so a request nobody can fill gives way to a group that can be made, and does not come back.
         */
        private Optional<Order> orderOf(String group) {
            Optional<Request> asked = HeldSupply.asked(want(group));
            List<ItemKey> items = items(group);
            Optional<ItemKey> makeable = asked.map(Request::item).filter(item -> Producers.canMake(level, settlement, item))
                    .or(() -> items.stream().filter(item -> Producers.canMake(level, settlement, item)).findFirst());
            boolean stuck = asked.filter(request -> Requests.deadEnd(settlement, request.id())).isPresent();
            return makeable.or(() -> asked.map(Request::item)).or(() -> items.stream().findFirst()).map(item -> {
                Rank rank;
                if (makeable.isPresent() && !stuck) {
                    rank = asked.isPresent() ? Rank.UNDER_WAY : Rank.MAKEABLE;
                } else {
                    rank = asked.isPresent() ? Rank.WAITING : Rank.OTHER;
                }
                return new Order(group, asked, item, rank);
            });
        }

        /** The items of a group a luxury slot takes, in the order of its tag. */
        private List<ItemKey> items(String group) {
            return StreamSupport.stream(BuiltInRegistries.ITEM.getTagOrEmpty(rules.possessions().get(group).items()).spliterator(), false)
                    .map(Holder<Item>::value).filter(item -> new ItemStack(item).is(LuxuryPossessions.GOODS)).map(ItemKey::of).toList();
        }

        private Comparator<ItemKey> byItemOrder(String group) {
            List<Item> order = items(group).stream().map(ItemKey::item).toList();
            return Comparator.<ItemKey>comparingInt(key -> order.indexOf(key.item())).thenComparing(ToolOrders.vanillaFirst());
        }
    }
}
