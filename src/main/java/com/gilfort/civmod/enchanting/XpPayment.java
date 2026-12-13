package com.gilfort.civmod.enchanting;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.gilfort.civmod.item.XpItems;
import com.gilfort.civmod.logistics.ItemKey;

/**
 * Pays a price in XP points with XP items from a store (vault {@code Jobs/Enchanter.md}): whole items of the tag
 * {@code civmod:xp_items}, each worth its point value. What the items carry above the price is not given back. The biggest
 * items go first, so a price takes as few items as it can; the last items are the smallest that still cover the rest.
 */
public final class XpPayment {

    /**
     * The items a price takes.
     *
     * @param items   the items to pay with, one entry per item; when the store cannot cover the price, what the store has
     *                and the items of the hand-in item it still lacks (so a message can name them)
     * @param covered whether the store holds enough
     */
    public record Payment(List<ItemKey> items, boolean covered) {
    }

    private record Kind(ItemKey key, int points, int available) {
    }

    private XpPayment() {
    }

    /**
     * @param price the points to pay, 1 or more
     * @param have  what the store holds, by thing
     * @return the items to pay with; with a hand-in item that carries no points and no XP item in the store, an uncovered
     *         payment without items
     */
    public static Payment choose(int price, Map<ItemKey, Integer> have) {
        List<Kind> kinds = have.entrySet().stream()
                .map(entry -> new Kind(entry.getKey(), XpItems.pointsOf(entry.getKey().toStack()), entry.getValue()))
                .filter(kind -> kind.points() > 0 && kind.available() > 0)
                .sorted(Comparator.comparingInt(Kind::points).reversed().thenComparing(kind -> kind.key().toString())).toList();
        List<ItemKey> items = new ArrayList<>();
        int[] taken = new int[kinds.size()];
        int rest = price;
        for (int i = 0; i < kinds.size() && rest > 0; i++) {
            taken[i] = Math.min(kinds.get(i).available(), rest / kinds.get(i).points());
            rest -= taken[i] * kinds.get(i).points();
        }
        while (rest > 0) {
            int next = nextToCover(kinds, taken, rest);
            if (next < 0) {
                break;
            }
            taken[next]++;
            rest -= kinds.get(next).points();
        }
        for (int i = 0; i < kinds.size(); i++) {
            for (int count = 0; count < taken[i]; count++) {
                items.add(kinds.get(i).key());
            }
        }
        if (rest <= 0) {
            return new Payment(items, true);
        }
        XpItems.HandIn handIn = XpItems.handIn();
        if (handIn.points() > 0) {
            ItemKey lacking = ItemKey.of(handIn.item());
            for (int count = 0; count < Math.ceilDiv(rest, handIn.points()); count++) {
                items.add(lacking);
            }
        }
        return new Payment(items, false);
    }

    /**
     * The next item to take for what is still unpaid: the smallest item that covers it alone, else the biggest left (it
     * brings the rest closer).
     *
     * @return the index of the kind to take one more of, -1 if the store has no item left
     */
    private static int nextToCover(List<Kind> kinds, int[] taken, int rest) {
        int smallestCovering = -1;
        int biggest = -1;
        for (int i = 0; i < kinds.size(); i++) {
            if (taken[i] >= kinds.get(i).available()) {
                continue;
            }
            if (biggest < 0) {
                biggest = i;
            }
            if (kinds.get(i).points() >= rest) {
                smallestCovering = i;
            }
        }
        return smallestCovering >= 0 ? smallestCovering : biggest;
    }
}
