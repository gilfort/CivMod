package com.gilfort.civmod.job;

import java.util.List;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;

/**
 * The needs of a settler as the Needs tab shows them.
 *
 * @param tier the tier the settler works in now
 * @param rows one row per need
 */
public record NeedsReport(int tier, List<Row> rows) {

    /** No needs to show. */
    public static final NeedsReport NONE = new NeedsReport(1, List.of());

    /**
     * One need. A data record with one component per drawn part of the row, hence more than five.
     *
     * @param tier   its tier
     * @param name   its name
     * @param met    whether it is met
     * @param detail the detail text
     * @param requirement what the need asks for, a second detail line; empty for none
     * @param icons  items shown with the detail, may be empty
     * @param tooltip the tooltip of the row, empty for none
     */
    public record Row(int tier, Component name, boolean met, Component detail, Component requirement, List<ItemStack> icons,
            Component tooltip) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Row> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Row::tier,
                ComponentSerialization.STREAM_CODEC, Row::name,
                ByteBufCodecs.BOOL, Row::met,
                ComponentSerialization.STREAM_CODEC, Row::detail,
                ComponentSerialization.STREAM_CODEC, Row::requirement,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list()), Row::icons,
                ComponentSerialization.STREAM_CODEC, Row::tooltip,
                Row::new);

        /**
         * @param tier   its tier
         * @param name   its name
         * @param met    whether it is met
         * @param detail the detail text
         * @param requirement what the need asks for, a second detail line; empty for none
         * @param icons  items shown with the detail, may be empty
         * @param tooltip the tooltip of the row, empty for none
         */
        public Row {
            icons = List.copyOf(icons);
        }

        /**
         * A row with one detail line and without a tooltip.
         *
         * @param tier   its tier
         * @param name   its name
         * @param met    whether it is met
         * @param detail the detail text
         * @param icons  items shown with the detail, may be empty
         */
        public Row(int tier, Component name, boolean met, Component detail, List<ItemStack> icons) {
            this(tier, name, met, detail, Component.empty(), icons, Component.empty());
        }
    }

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, NeedsReport> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, NeedsReport::tier,
            Row.STREAM_CODEC.apply(ByteBufCodecs.list()), NeedsReport::rows,
            NeedsReport::new);

    /**
     * @param tier the tier the settler works in now
     * @param rows one row per need
     */
    public NeedsReport {
        rows = List.copyOf(rows);
    }

    /**
     * @param tier a tier
     * @return the rows of that tier (empty: the Needs tab hides it)
     */
    public List<Row> rows(int tier) {
        return rows.stream().filter(row -> row.tier() == tier).toList();
    }
}
