package com.gilfort.civmod.luxury;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

/**
 * One group of luxury items (vault {@code Systems/Needs.md}): a settler counts each group once, however many of its items it owns.
 * The items must also be in {@link LuxuryPossessions#GOODS}, or no luxury slot takes them.
 *
 * @param items  the items of the group
 * @param points the points the group gives
 * @param days   the days an item lasts in a luxury slot, {@link #ENDLESS} for no end
 * @param fetchOrder which group a settler fetches first: the lower number
 */
public record LuxuryGroup(TagKey<Item> items, int points, int days, int fetchOrder) {

    /** The {@code days} of a group whose items do not run out. */
    public static final int ENDLESS = 0;
    /** The longest life a data pack can give an item. */
    private static final int MAX_DAYS = 10_000;
    /** The {@code fetch_order} of a group a data pack adds without one: after the groups of the mod. */
    private static final int LAST = 100;

    static LuxuryGroup of(String tagPath, int points, int days, int fetchOrder) {
        return new LuxuryGroup(TagKey.create(Registries.ITEM, CivMod.id(tagPath)), points, days, fetchOrder);
    }

    /** What one data file says about a group: missing values keep those of the files before. */
    record Part(Optional<Identifier> items, Optional<Integer> points, Optional<Integer> days, Optional<Integer> fetchOrder) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.optionalFieldOf("items").forGetter(Part::items),
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("points").forGetter(Part::points),
                Codec.intRange(ENDLESS, MAX_DAYS).optionalFieldOf("days").forGetter(Part::days),
                Codec.intRange(0, LAST).optionalFieldOf("fetch_order").forGetter(Part::fetchOrder)
        ).apply(instance, Part::new));

        /**
         * @param name the group's name
         * @param base the group so far, empty for a new one
         * @return the group with these values
         * @throws IllegalArgumentException for a new group without items or points
         */
        LuxuryGroup over(String name, Optional<LuxuryGroup> base) {
            if (base.isEmpty() && (items.isEmpty() || points.isEmpty())) {
                throw new IllegalArgumentException("The new luxury group " + name + " needs items and points");
            }
            return new LuxuryGroup(items.map(tag -> TagKey.create(Registries.ITEM, tag)).orElseGet(() -> base.orElseThrow().items()),
                    points.orElseGet(() -> base.orElseThrow().points()), days.orElseGet(() -> base.map(LuxuryGroup::days).orElse(ENDLESS)),
                    fetchOrder.orElseGet(() -> base.map(LuxuryGroup::fetchOrder).orElse(LAST)));
        }
    }
}
