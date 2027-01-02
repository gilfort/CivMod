package com.gilfort.civmod.npc;

import com.gilfort.civmod.CivMod;

import net.minecraft.resources.Identifier;

/**
 * The skin pool of settlers: the two base skins of the mod, in the texture layout of the vanilla villager
 * (vault {@code Systems/Look.md}, decisions of 2026-12-14).
 */
public final class SettlerSkins {

    private static final String[] NAMES = {"plains", "taiga"};

    /** Number of skins in the pool. */
    public static final int COUNT = NAMES.length;

    private SettlerSkins() {
    }

    /**
     * @param index a skin index
     * @return the texture file of the skin
     */
    public static Identifier texture(int index) {
        return CivMod.id("textures/entity/settler/" + NAMES[Math.floorMod(index, COUNT)] + ".png");
    }
}
