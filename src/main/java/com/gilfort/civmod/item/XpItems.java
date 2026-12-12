package com.gilfort.civmod.item;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.registry.ModItems;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The XP items (vault {@code Systems/Settler XP.md}): items of the tag {@link #TAG} that carry settler experience. This is
 * the lookup the rest of the mod uses: {@link #pointsOf} says what a stack is worth, {@link #handIn} says which item
 * settlers put down and how many points one of it carries. The numbers come from {@link XpItemRules}.
 */
public final class XpItems {

    /** The items the Enchanter and the player accept as XP; a pack adds its own items here. */
    public static final TagKey<Item> TAG = TagKey.create(Registries.ITEM, CivMod.id("xp_items"));

    /**
     * The item settlers hand in.
     *
     * @param item   the item
     * @param points the points one item carries (more than 0 unless a pack set the own item to 0 points; then nothing is handed in)
     */
    public record HandIn(Item item, int points) {

        /**
         * @param count how many items
         * @return a stack of the item
         */
        public ItemStack stack(int count) {
            return new ItemStack(item, count);
        }
    }

    /** The rules in force and what was worked out from them; replaced as a whole on a reload. */
    private static final class State {

        private final XpItemRules rules;
        private final Set<Identifier> reportedWithoutPoints = new HashSet<>();
        private @Nullable HandIn handIn;

        State(XpItemRules rules) {
            this.rules = rules;
        }
    }

    private static State current = new State(XpItemRules.FALLBACK);

    private XpItems() {
    }

    /**
     * Replaces the rules in force until the next reload (GameTests name another item this way).
     *
     * @param rules the rules to use
     */
    public static void use(XpItemRules rules) {
        current = new State(rules);
    }

    /**
     * What a stack of one item carries, counted for one item of it.
     *
     * @param stack the stack to look at
     * @return the points of one item, or 0 if the item is not in the tag {@link #TAG} or has no point value; an item in the tag
     *         without a value is logged once per reload
     */
    public static int pointsOf(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(TAG)) {
            return 0;
        }
        State state = current;
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        int points = state.rules.points().getOrDefault(id, 0);
        if (points == 0 && state.reportedWithoutPoints.add(id)) {
            CivMod.LOGGER.warn("{} is in the tag {} but has no point value in civmod_xp_items, so it counts for nothing", id, TAG.location());
        }
        return points;
    }

    /**
     * The item settlers put down: the one {@code xp_item} names, or the Experience Nugget if that item does not exist, is not in
     * the tag {@link #TAG} or has no point value (the log says which).
     *
     * @return the item and its points
     */
    public static HandIn handIn() {
        State state = current;
        if (state.handIn == null) {
            state.handIn = resolve(state.rules);
        }
        return state.handIn;
    }

    private static HandIn resolve(XpItemRules rules) {
        Identifier named = rules.xpItem();
        Optional<Item> found = BuiltInRegistries.ITEM.getOptional(named);
        if (found.isEmpty()) {
            CivMod.LOGGER.warn("xp_item {} does not exist (is a mod missing?), settlers hand in {}", named, ModItems.EXPERIENCE_NUGGET.getId());
            return own(rules);
        }
        if (!found.get().getDefaultInstance().is(TAG)) {
            CivMod.LOGGER.warn("xp_item {} is not in the tag {}, settlers hand in {}", named, TAG.location(), ModItems.EXPERIENCE_NUGGET.getId());
            return own(rules);
        }
        int points = rules.points().getOrDefault(named, 0);
        if (points == 0) {
            CivMod.LOGGER.warn("xp_item {} has no point value in civmod_xp_items, settlers hand in {}", named, ModItems.EXPERIENCE_NUGGET.getId());
            return own(rules);
        }
        return new HandIn(found.get(), points);
    }

    private static HandIn own(XpItemRules rules) {
        return new HandIn(ModItems.EXPERIENCE_NUGGET.get(), rules.points().getOrDefault(ModItems.EXPERIENCE_NUGGET.getId(), 0));
    }
}
