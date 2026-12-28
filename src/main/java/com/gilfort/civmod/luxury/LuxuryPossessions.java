package com.gilfort.civmod.luxury;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModDataComponents;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The luxury slots of a settler ({@link Settler#LUXURY_START}): what its possessions give. Each group counts once.
 */
public final class LuxuryPossessions {

    /** The items a luxury slot takes: a tag, so the client knows them too. It holds the items of every group. */
    public static final TagKey<Item> GOODS = TagKey.create(Registries.ITEM, CivMod.id("luxury_goods"));

    private LuxuryPossessions() {
    }

    /**
     * @param inventory the settler's inventory
     * @param rules     the rules
     * @return the names of the groups that lie in the luxury slots
     */
    public static Set<String> owned(Container inventory, LuxuryRules rules) {
        return IntStream.range(Settler.LUXURY_START, Settler.LUXURY_START + Settler.LUXURY_SIZE)
                .mapToObj(inventory::getItem).flatMap(stack -> rules.groupOf(stack).stream()).collect(Collectors.toSet());
    }

    /**
     * The passing of days for the items in the luxury slots (vault {@code Systems/Needs.md}): each loses the days since it was
     * last counted, at most those since the settler last counted, so a day outside a slot does not count. An item without days
     * left vanishes.
     *
     * @param work      the settler's work, which keeps its luxury
     * @param inventory the settler's inventory
     * @param today     the settler's day
     */
    public static void age(SettlerWork work, Container inventory, long today) {
        LuxuryRules rules = LuxuryRules.get();
        long counted = work.luxury().aged();
        for (int slot = Settler.LUXURY_START; slot < Settler.LUXURY_START + Settler.LUXURY_SIZE; slot++) {
            ItemStack stack = inventory.getItem(slot);
            LuxuryLife life = life(stack, rules, today);
            if (life == null || life.day() >= today) {
                continue;
            }
            long passed = counted < 0 ? 1 : Math.max(1, today - Math.max(life.day(), counted));
            if (passed >= life.daysLeft()) {
                inventory.setItem(slot, ItemStack.EMPTY);
            } else {
                stack.set(ModDataComponents.LUXURY_LIFE.get(), new LuxuryLife(life.daysLeft() - (int) passed, today));
            }
        }
        if (today > counted) {
            work.setLuxury(work.luxury().agedOn(today));
        }
        changed(work, inventory, today);
    }

    /** The days left of an item in a luxury slot, written on it the first time; null for an item that does not run out. */
    private static @Nullable LuxuryLife life(ItemStack stack, LuxuryRules rules, long today) {
        int days = rules.groupOf(stack).map(group -> rules.possessions().get(group).days()).orElse(LuxuryGroup.ENDLESS);
        if (days == LuxuryGroup.ENDLESS) {
            return null;
        }
        LuxuryLife life = stack.get(ModDataComponents.LUXURY_LIFE.get());
        if (life == null) {
            life = new LuxuryLife(days, today);
            stack.set(ModDataComponents.LUXURY_LIFE.get(), life);
        }
        return life;
    }

    /**
     * Brings the possessions part of the score up to date with the slots.
     *
     * @param work      the settler's work, which keeps its luxury
     * @param inventory the settler's inventory
     * @param today     the settler's day: an item new in a slot has its days from now
     */
    public static void changed(SettlerWork work, Container inventory, long today) {
        LuxuryRules rules = LuxuryRules.get();
        for (int slot = Settler.LUXURY_START; slot < Settler.LUXURY_START + Settler.LUXURY_SIZE; slot++) {
            life(inventory.getItem(slot), rules, today);
        }
        int points = owned(inventory, rules).stream().mapToInt(group -> rules.possessions().get(group).points()).sum();
        if (points != work.luxury().possessions()) {
            work.setLuxury(work.luxury().withPossessions(points));
        }
    }
}
