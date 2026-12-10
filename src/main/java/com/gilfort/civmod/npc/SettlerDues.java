package com.gilfort.civmod.npc;

import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.settlement.Dues;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;

/**
 * Hands a loaded settler what {@link Dues} keeps for it: diary entries and pay for teaching.
 */
public final class SettlerDues {

    private SettlerDues() {
    }

    /**
     * @param level   the dimension
     * @param settler a loaded settler
     */
    public static void collect(ServerLevel level, Settler settler) {
        Dues.Due due = SettlementData.get(level).dues().take(settler.getUUID());
        due.diary().forEach(entry -> Diary.write(settler, entry));
        due.taught().forEach(taught -> settler.getWork().payForTeaching(level, taught.desk(), taught.day()));
    }
}
