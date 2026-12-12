package com.gilfort.civmod.compat.ftbteams;

import com.gilfort.civmod.ownership.Ownership;

import net.neoforged.fml.ModList;

/**
 * FTB Teams as a source of teams for the ownership rule (spec #490). FTB Teams is an optional mod: this class names none of its
 * types, so it loads without the mod. {@link FtbTeamsSource} names them and is only touched after the mod is found.
 */
public final class FtbTeamsCompat {

    /** The mod id of FTB Teams. A compile-time constant, so code that runs without the mod can read it. */
    public static final String MOD_ID = "ftbteams";

    private FtbTeamsCompat() {
    }

    /**
     * Adds FTB Teams to the team sources of {@link Ownership} when the mod is loaded. Call it once on common setup.
     *
     * @return whether the mod is loaded and the source was added
     */
    public static boolean registerIfLoaded() {
        if (!ModList.get().isLoaded(MOD_ID)) {
            return false;
        }
        Ownership.addTeamSource(new FtbTeamsSource());
        return true;
    }
}
