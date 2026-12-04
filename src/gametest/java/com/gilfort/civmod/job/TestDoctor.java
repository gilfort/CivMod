package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Lets GameTests use up the Doctor's stock and see who visits an Infirmary. */
public final class TestDoctor {

    private TestDoctor() {
    }

    /**
     * @param settler a settler
     * @return whether it walks to an Infirmary or waits there
     */
    public static boolean visits(Settler settler) {
        return settler.getWork().activity() == Schedule.Activity.PATIENT;
    }

    /**
     * @param level     the level
     * @param doctor    the Doctor
     * @param infirmary its Infirmary
     * @return whether a dose of water bottle and kelp was there and is used up now
     */
    public static boolean useDose(ServerLevel level, Settler doctor, BlockPos infirmary) {
        return DoctorSupply.useDose(level, doctor.getWork(), JobBlockSite.at(level, infirmary).orElseThrow());
    }
}
