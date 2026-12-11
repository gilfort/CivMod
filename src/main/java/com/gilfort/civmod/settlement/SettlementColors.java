package com.gilfort.civmod.settlement;

import java.util.List;
import java.util.stream.Stream;

import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.DyeColor;

/**
 * Palette of settlement colours.
 * <p>
 * Based on the colour-blind safe Okabe–Ito palette, without vermillion (red is reserved for errors and the
 * unconnected marker) and black (invisible as particles at night).
 */
public final class SettlementColors {

    /** Default colour (bluish green), also used for settlements saved before colours existed. */
    public static final int DEFAULT = 0x009E73;

    /** All selectable colours as RGB. */
    public static final List<Integer> PALETTE = List.of(
            DEFAULT,   // bluish green
            0xE69F00,  // orange
            0x56B4E9,  // sky blue
            0xF0E442,  // yellow
            0x0072B2,  // blue
            0xCC79A7); // reddish purple

    /**
     * Every colour a player may choose for a settlement: the palette and the dye colours, without red (reserved for errors and the
     * unconnected marker) and black (invisible as particles at night).
     */
    private static final List<Integer> SELECTABLE = Stream.concat(PALETTE.stream(), Stream.of(DyeColor.values())
            .filter(dye -> dye != DyeColor.RED && dye != DyeColor.BLACK)
            .map(dye -> dye.getTextureDiffuseColor() & 0xFFFFFF)).distinct().toList();

    private SettlementColors() {
    }

    /**
     * @return the colours a player may choose, as RGB: the palette first, then the dye colours
     */
    public static List<Integer> selectable() {
        return SELECTABLE;
    }

    /**
     * @param rgb a colour of {@link #selectable()}
     * @return its name: the dye's name, or "Palette colour N" for one of the {@link #PALETTE}
     * @throws IllegalArgumentException if the colour is not selectable
     */
    public static Component nameOf(int rgb) {
        int palette = PALETTE.indexOf(rgb);
        if (palette >= 0) {
            return Component.translatable("civmod.settlement.colour.palette", palette + 1);
        }
        return Stream.of(DyeColor.values()).filter(dye -> (dye.getTextureDiffuseColor() & 0xFFFFFF) == rgb).findFirst()
                .<Component>map(dye -> Component.translatable("color.minecraft." + dye.getName()))
                .orElseThrow(() -> new IllegalArgumentException("Not a selectable settlement colour: " + Integer.toHexString(rgb)));
    }

    /**
     * @param rgb a colour sent by a client
     * @return whether it is one a player may choose
     */
    public static boolean isSelectable(int rgb) {
        return SELECTABLE.contains(rgb);
    }

    /**
     * @param random the random source
     * @return a random palette colour
     */
    public static int random(RandomSource random) {
        return PALETTE.get(random.nextInt(PALETTE.size()));
    }
}
