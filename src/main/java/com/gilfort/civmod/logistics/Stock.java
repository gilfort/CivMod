package com.gilfort.civmod.logistics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * What a visitor reaches at one place: the containers it may take from and put into, seen as one list of slots
 * (vault {@code Jobs/Clerk.md}). At a Clerk JobBlock that is the linked storage, through a working Clerk at its
 * counter or as staff (the block has no slots of its own); anywhere else the one container. Built by {@link ClerkStorage#stock}.
 * <p>
 * At a Clerk JobBlock the counts come from its stock view ({@link ClerkStock}): counted at most once per tick, kept
 * right by every transaction made through this Stock. Taking always works on the real containers and corrects the
 * view when it finds less than expected. Anywhere else the container is counted on every access. A Stock is not kept
 * across ticks.
 * <p>
 * Items a Clerk reserved for a Delivery task ({@code Reservations}) are not reachable for anybody else: counts, slots
 * and takes leave them out, from what this Stock reaches.
 */
public final class Stock {

    /** Nothing reachable. */
    public static final Stock EMPTY = new Stock(List.of(), null, false);

    private final List<Part> parts;
    private final @Nullable List<StockSummary> summaries;
    private final boolean counter;
    private final Map<ItemKey, Integer> reserved;

    /**
     * Keeps the stock view of one container right when CivMod changes the container.
     */
    interface Tracker {

        /** For a container without a stock view. */
        Tracker NONE = new Tracker() {
            @Override
            public long mark() {
                return 0L;
            }

            @Override
            public void changed(long mark, ItemResource resource, long delta) {
            }

            @Override
            public void drained(Item item) {
            }

            @Override
            public void reread() {
            }
        };

        /**
         * @return a mark taken right before a transaction
         */
        long mark();

        /**
         * Writes a committed transaction through.
         *
         * @param mark     the mark taken before it
         * @param resource the resource moved
         * @param delta    how much came in (negative: went out)
         */
        void changed(long mark, ItemResource resource, long delta);

        /**
         * Re-reads the container at once if its view still counts an item that taking found none of.
         *
         * @param item the item the real container has no more of
         */
        void drained(Item item);

        /**
         * Re-reads the container at once: an extraction found less than the view expected.
         */
        void reread();
    }

    /**
     * One container of a Stock.
     *
     * @param handler the container
     * @param tracker keeps its stock view right
     */
    record Part(ResourceHandler<ItemResource> handler, Tracker tracker) {
    }

    /**
     * @param handlers the containers in order, counted on every access
     * @param counter  whether this is the whole storage of a working Clerk, served at its counter
     */
    static Stock live(List<ResourceHandler<ItemResource>> handlers, boolean counter) {
        return new Stock(handlers.stream().map(handler -> new Part(handler, Tracker.NONE)).toList(), null, counter);
    }

    /**
     * @param parts     the containers in order (the linked containers of a Clerk in linking order)
     * @param summaries the stock view of all of them, null to count them on every access
     * @param counter   whether this is the whole storage of a working Clerk, served at its counter
     */
    Stock(List<Part> parts, @Nullable List<StockSummary> summaries, boolean counter) {
        this(parts, summaries, counter, Map.of());
    }

    private Stock(List<Part> parts, @Nullable List<StockSummary> summaries, boolean counter, Map<ItemKey, Integer> reserved) {
        this.parts = List.copyOf(parts);
        this.summaries = summaries == null ? null : List.copyOf(summaries);
        this.counter = counter;
        this.reserved = Map.copyOf(reserved);
    }

    /**
     * @param more the amounts reserved or held for others, by item
     * @return this Stock without them (and without what it was already without)
     */
    Stock without(Map<ItemKey, Integer> more) {
        if (more.isEmpty()) {
            return this;
        }
        Map<ItemKey, Integer> all = new HashMap<>(reserved);
        more.forEach((item, count) -> all.merge(item, count, Integer::sum));
        return new Stock(parts, summaries, counter, all);
    }

    /**
     * @return whether this is the whole storage of a working Clerk: what is taken from it is a hand-out
     */
    public boolean counter() {
        return counter;
    }

    /**
     * @return whether nothing is reachable
     */
    public boolean isEmpty() {
        return parts.isEmpty();
    }

    /**
     * Reads the real containers (for picking a slot to take from).
     *
     * @return one stack (count 1) per slot of all containers, empty stacks for empty slots and for items that are all
     *         reserved; indices are valid for {@link #takeOne}
     */
    public List<ItemStack> contents() {
        List<ItemStack> stacks = new ArrayList<>();
        Set<ItemKey> hidden = new HashSet<>();
        reserved.keySet().stream().filter(item -> available(item) <= 0).forEach(hidden::add);
        for (Part part : parts) {
            ResourceHandler<ItemResource> handler = part.handler();
            for (int i = 0; i < handler.size(); i++) {
                ItemResource resource = handler.getResource(i);
                stacks.add(resource.isEmpty() || (!hidden.isEmpty() && hidden.contains(ItemKey.of(resource))) ? ItemStack.EMPTY : resource.toStack());
            }
        }
        return stacks;
    }

    private List<StockSummary> summaries() {
        return summaries != null ? summaries : parts.stream().map(part -> StockSummary.of(part.handler())).toList();
    }

    /**
     * @param kind which items count
     * @return how many of them are reachable
     */
    public int count(Predicate<ItemStack> kind) {
        long total = 0;
        for (StockSummary summary : summaries()) {
            total += summary.count(kind);
        }
        for (Map.Entry<ItemKey, Integer> entry : reserved.entrySet()) {
            if (kind.test(entry.getKey().toStack())) {
                total -= Math.min(entry.getValue(), held(entry.getKey()));
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /**
     * @param item a thing (item and relevant components)
     * @return how many of it are reachable: a lookup in the stock view, no predicate over every stack
     */
    public int count(ItemKey item) {
        return available(item);
    }

    /** How many of a thing the containers hold, reserved ones included. */
    private int held(ItemKey item) {
        long total = 0;
        for (StockSummary summary : summaries()) {
            total += summary.amount(item);
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** How many of an item are reachable: held minus reserved. */
    private int available(ItemKey item) {
        return Math.max(0, held(item) - reserved.getOrDefault(item, 0));
    }

    /**
     * @return how many of each item are reachable (components ignored)
     */
    public Map<ItemKey, Integer> counts() {
        Map<ItemKey, Integer> counts = new HashMap<>();
        summaries().forEach(summary -> summary.addCounts(counts));
        reserved.forEach((item, count) -> counts.computeIfPresent(item, (key, held) -> held > count ? held - count : null));
        return counts;
    }

    /**
     * Reads the real containers once (for the Clerk's storage terminal). Stacks with different components stay apart.
     * What is reserved for others is taken off the entries of that item, the entry without components first.
     *
     * @return how many of each resource are reachable, in no particular order
     */
    public Map<ItemResource, Long> entries() {
        Map<ItemResource, Long> entries = new HashMap<>();
        for (Part part : parts) {
            ResourceHandler<ItemResource> handler = part.handler();
            for (int i = 0; i < handler.size(); i++) {
                ItemResource resource = handler.getResource(i);
                if (!resource.isEmpty()) {
                    entries.merge(resource, handler.getAmountAsLong(i), Long::sum);
                }
            }
        }
        reserved.forEach((item, count) -> {
            long rest = count;
            ItemResource plain = ItemResource.of(item.toStack());
            rest = reduce(entries, plain, rest);
            for (ItemResource resource : List.copyOf(entries.keySet())) {
                if (rest <= 0) {
                    break;
                }
                if (ItemKey.of(resource).equals(item)) {
                    rest = reduce(entries, resource, rest);
                }
            }
        });
        return entries;
    }

    /** Takes up to {@code rest} off one entry and returns what is left to take off. */
    private static long reduce(Map<ItemResource, Long> entries, ItemResource resource, long rest) {
        Long held = entries.get(resource);
        if (held == null || rest <= 0) {
            return rest;
        }
        long off = Math.min(held, rest);
        if (held - off > 0) {
            entries.put(resource, held - off);
        } else {
            entries.remove(resource);
        }
        return rest - off;
    }

    /**
     * Takes up to {@code count} of one exact resource (item and components), container by container, leaving what is
     * reserved for others.
     *
     * @param resource the resource
     * @param count    how many at most
     * @return the taken stack, empty if none
     */
    public ItemStack take(ItemResource resource, int count) {
        int rest = count;
        if (!reserved.isEmpty()) {
            ItemKey key = ItemKey.of(resource);
            rest = reserved.containsKey(key) ? Math.min(count, available(key)) : count;
        }
        int total = 0;
        for (Part part : parts) {
            if (rest <= 0) {
                break;
            }
            ResourceHandler<ItemResource> handler = part.handler();
            for (int i = 0; i < handler.size() && rest > 0; i++) {
                if (!handler.getResource(i).equals(resource)) {
                    continue;
                }
                long mark = part.tracker().mark();
                try (Transaction transaction = Transaction.openRoot()) {
                    int extracted = handler.extract(i, resource, rest, transaction);
                    transaction.commit();
                    if (extracted > 0) {
                        part.tracker().changed(mark, resource, -extracted);
                        total += extracted;
                        rest -= extracted;
                    }
                }
            }
            if (rest > 0) {
                part.tracker().drained(resource.getItem());
            }
        }
        return total > 0 ? resource.toStack(total) : ItemStack.EMPTY;
    }

    /**
     * @param kind which items count
     * @return whether any of them is reachable
     */
    public boolean contains(Predicate<ItemStack> kind) {
        if (!reserved.isEmpty()) {
            return count(kind) > 0;
        }
        return summaries().stream().anyMatch(summary -> summary.contains(kind));
    }

    /**
     * Takes up to {@code count} items of a kind, container by container, leaving what is reserved for others. Stacks
     * without any changed component go first, so a renamed one is only taken once no unchanged one is left. A
     * container left behind with items still to take has none of them left; if its stock view still counts some, it is
     * re-read.
     *
     * @param key   the thing (item and relevant components)
     * @param count how many at most
     * @return the taken stacks
     */
    public List<ItemStack> take(ItemKey key, int count) {
        List<ItemStack> taken = new ArrayList<>();
        int rest = reserved.containsKey(key) ? Math.min(count, available(key)) : count;
        ItemResource unchanged = ItemResource.of(key.toStack());
        for (Part part : parts) {
            rest = take(part, unchanged::equals, rest, taken);
        }
        for (Part part : parts) {
            if (rest <= 0) {
                break;
            }
            rest = take(part, key::matches, rest, taken);
            if (rest > 0) {
                part.tracker().drained(key.item());
            }
        }
        return taken;
    }

    /** Takes up to {@code rest} of the fitting resources out of one container and returns what is left to take. */
    private static int take(Part part, Predicate<ItemResource> fits, int rest, List<ItemStack> taken) {
        ResourceHandler<ItemResource> handler = part.handler();
        for (int i = 0; i < handler.size() && rest > 0; i++) {
            ItemResource resource = handler.getResource(i);
            if (!fits.test(resource)) {
                continue;
            }
            long mark = part.tracker().mark();
            try (Transaction transaction = Transaction.openRoot()) {
                int extracted = handler.extract(i, resource, rest, transaction);
                transaction.commit();
                if (extracted > 0) {
                    part.tracker().changed(mark, resource, -extracted);
                    taken.add(resource.toStack(extracted));
                    rest -= extracted;
                }
            }
        }
        return rest;
    }

    /**
     * Takes one item out of a slot.
     *
     * @param index the slot index in {@link #contents()}
     * @return the item, empty if nothing could be taken (the container is then re-read into the stock view) or all of
     *         that item is reserved
     */
    public ItemStack takeOne(int index) {
        int rest = index;
        for (Part part : parts) {
            ResourceHandler<ItemResource> handler = part.handler();
            if (rest >= handler.size()) {
                rest -= handler.size();
                continue;
            }
            ItemResource resource = handler.getResource(rest);
            if (!resource.isEmpty() && !reserved.isEmpty() && reserved.containsKey(ItemKey.of(resource)) && available(ItemKey.of(resource)) <= 0) {
                return ItemStack.EMPTY;
            }
            if (!resource.isEmpty()) {
                long mark = part.tracker().mark();
                try (Transaction transaction = Transaction.openRoot()) {
                    if (handler.extract(rest, resource, 1, transaction) == 1) {
                        transaction.commit();
                        part.tracker().changed(mark, resource, -1);
                        return resource.toStack(1);
                    }
                }
            }
            part.tracker().reread();
            return ItemStack.EMPTY;
        }
        return ItemStack.EMPTY;
    }

    /**
     * Tries a stack out without changing anything.
     *
     * @param stack the stack
     * @return how many of it {@link #insert} would take
     */
    public int fits(ItemStack stack) {
        int rest = stack.getCount();
        ItemResource resource = ItemResource.of(stack);
        for (Part part : parts) {
            if (rest <= 0) {
                break;
            }
            // The transaction is never committed: the insert is only a test.
            try (Transaction transaction = Transaction.openRoot()) {
                rest -= ResourceHandlerUtil.insertStacking(part.handler(), resource, rest, transaction);
            }
        }
        return stack.getCount() - rest;
    }

    /**
     * Puts a stack in, container by container (a Clerk's linked containers in linking order).
     *
     * @param stack the stack
     * @return what did not fit
     */
    public ItemStack insert(ItemStack stack) {
        ItemStack rest = stack.copy();
        for (Part part : parts) {
            if (rest.isEmpty()) {
                break;
            }
            ItemResource resource = ItemResource.of(rest);
            long mark = part.tracker().mark();
            try (Transaction transaction = Transaction.openRoot()) {
                int inserted = ResourceHandlerUtil.insertStacking(part.handler(), resource, rest.getCount(), transaction);
                transaction.commit();
                if (inserted > 0) {
                    part.tracker().changed(mark, resource, inserted);
                }
                rest.shrink(inserted);
            }
        }
        return rest;
    }
}
