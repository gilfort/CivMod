package com.gilfort.civmod.settlement;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.SettlerPast;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The achievements in the Settlement Chronicle (vault {@code Systems/Chronicle.md}): a settler's first masterwork, level 100 and
 * first successful mission. Each is written once per settler and Job; the settler remembers which, so a line does not come again
 * after a revival or in another settlement. The parameters of such a line are the settler's name and the Job's id.
 */
public final class SettlementAchievements {

    /** The settler's name and the Job's id. */
    private static final int PARAMS = 2;

    private SettlementAchievements() {
    }

    /**
     * Writes an achievement of a settler, unless the chronicle has told it already. A settler without a settlement achieves
     * nothing yet.
     *
     * @param settler a loaded settler
     * @param type    the type of the line, one of the achievements
     * @param job     the Job it was achieved in
     */
    public static void writeFirst(Settler settler, SettlementEntryType type, Job job) {
        SettlerPast.Achievement achievement = new SettlerPast.Achievement(ModSettlementEntryTypes.REGISTRY.getKey(type), job.id());
        if (!settler.getPast().hasAchieved(achievement)
                && SettlementChronicle.write(settler, type, List.of(settler.getName().getString(), job.id().toString()))) {
            settler.getPast().addAchievement(achievement);
        }
    }

    /**
     * @param type the id of an achievement's line type
     * @return the type, whose words name the settler and the Job: "Berta reached level 100 as a Smith."
     */
    public static SettlementEntryType entryType(Identifier type) {
        String key = type.toLanguageKey("settlement_chronicle");
        return new SettlementEntryType(params -> {
            if (params.size() < PARAMS) {
                CivMod.LOGGER.warn("Settlement entry {} needs {} parameters, found {}: {}", type, PARAMS, params.size(), params);
                return Component.literal(String.join(" ", params));
            }
            return Component.translatable(key, params.getFirst(), ModJobs.indefiniteName(params.get(1)));
        });
    }
}
