package com.gilfort.civmod.chronicle;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.DiaryEntryType;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.food.FavouriteMeal;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.OriginText;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;

/**
 * Writes into the diary of a settler (vault {@code Systems/Chronicle.md}). Every entry is written on an event, never on a tick: the
 * arrival, joining a settlement, the loss of a home and what the settler tells in a talk. Entries are numbered from the founding of
 * the settlement the settler last joined. The public way in for addons is {@link com.gilfort.civmod.api.CivModApi#addDiaryEntry}.
 */
public final class Diary {

    /** How a favourite meal came out. */
    public enum Reveal implements StringRepresentable {
        /** The settler told it in a talk. */
        TOLD("told"),
        /** The settler ate it for the first time. */
        EATEN("eaten");

        private final String serializedName;

        Reveal(String serializedName) {
            this.serializedName = serializedName;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }

    private Diary() {
    }

    /**
     * Writes an entry dated with the settlement day of what happens now.
     *
     * @param settler a settler
     * @param type    the type of the entry, registered in the {@code civmod:diary_entry_type} registry
     * @param params  the text parameters of the type
     * @return whether the entry was written: not on the client, and not when the diary is full of permanent entries
     */
    public static boolean add(Settler settler, DiaryEntryType type, List<String> params) {
        return settler.level() instanceof ServerLevel level && write(settler,
                entry(type, params, settler.getPast().chronicle().settlementDay(settler.getWork().eventDay(level))));
    }

    /**
     * @param type          the type of the entry, registered in the {@code civmod:diary_entry_type} registry
     * @param params        the text parameters of the type
     * @param settlementDay the day the entry is dated with, empty for a diary that counts from no settlement
     * @return the entry
     */
    public static DiaryEntry entry(DiaryEntryType type, List<String> params, Optional<Long> settlementDay) {
        Identifier id = ModDiaryEntryTypes.REGISTRY.getKey(type);
        if (id == null) {
            throw new IllegalArgumentException("A diary entry type must be registered before it is used: " + type);
        }
        return new DiaryEntry(id, params, settlementDay);
    }

    /**
     * Writes an entry that was made by {@link #entry}, with the day it was made on.
     *
     * @param settler a settler (server side)
     * @param entry   the entry
     * @return whether the entry was written: not when the diary is full of permanent entries
     */
    public static boolean write(Settler settler, DiaryEntry entry) {
        Chronicle before = settler.getPast().chronicle();
        Chronicle after = before.with(entry, Diary::isPermanent);
        settler.getPast().setChronicle(after);
        return after != before;
    }

    /**
     * The first entry of a settler that arrives: why it came and who took it in.
     *
     * @param settler a settler that has just got its origin
     * @param origin  the origin
     */
    public static void arrival(Settler settler, SettlerOrigin origin) {
        add(settler, ModDiaryEntryTypes.ARRIVAL.get(),
                List.of(origin.reason().map(Identifier::toString).orElse(""), origin.rescuer().map(rescuer -> rescuer.name()).orElse("")));
    }

    /**
     * The entry of a visitor that joins a settlement: the reason it came to the inn and how long the settlement has existed.
     *
     * @param settler the visitor, now a settler
     */
    public static void joined(Settler settler) {
        String reason = settler.getPast().origin().flatMap(SettlerOrigin::reason).map(Identifier::toString).orElse("");
        add(settler, ModDiaryEntryTypes.JOINED.get(), List.of(reason, settlementAge(settler)));
    }

    /**
     * The entry of a homeless settler that a settlement took in: how long that settlement has existed, which explains why the day
     * numbers of its diary jump.
     *
     * @param settler the settler, a member again
     */
    public static void newSettlement(Settler settler) {
        add(settler, ModDiaryEntryTypes.NEW_SETTLEMENT.get(), List.of(settlementAge(settler)));
    }

    /**
     * The entry of a settler that has lost its settlement. A settler that is homeless already gets none.
     *
     * @param settler the settler, before it leaves its settlement
     */
    public static void homeless(Settler settler) {
        if (settler.isHomeless()) {
            return;
        }
        add(settler, ModDiaryEntryTypes.HOMELESS.get(), List.of());
    }

    /**
     * The entry of a settler that a player brought back from the dead.
     *
     * @param settler the settler, alive again
     * @param player  the name of the player who revived it
     */
    public static void nearDeath(Settler settler, String player) {
        add(settler, ModDiaryEntryTypes.NEAR_DEATH.get(), List.of(player));
    }

    /**
     * Builds the arrival text: "<reason> <player> took me in."; without a reason "I came to this place.", without a rescuer only the
     * reason.
     *
     * @param params the reason id (empty for none) and the rescuer's name (empty for none)
     * @return the text
     */
    public static Component arrivalText(List<String> params) {
        Component why = params.stream().findFirst().map(Identifier::tryParse).<Component>map(reason -> Component.translatable(OriginText.key("reason", reason)))
                .orElseGet(() -> Component.translatable("diary.civmod.arrival.no_reason"));
        if (params.size() < 2 || params.get(1).isEmpty()) {
            return why;
        }
        return Component.translatable("diary.civmod.arrival.rescued", why, params.get(1));
    }

    /**
     * Builds the text of the entry of a visitor that joined: "I joined the settlement. <reason> <age of the settlement>".
     *
     * @param params the reason id (empty for none) and the settlement's age in days; entries from before the age was kept have the
     *               reason only, or nothing
     * @return the text
     */
    public static Component joinedText(List<String> params) {
        Component joined = params.stream().findFirst().filter(reason -> !reason.isEmpty()).map(Identifier::tryParse)
                .<Component>map(reason -> Component.translatable("diary.civmod.joined.reason", Component.translatable(OriginText.key("reason", reason))))
                .orElseGet(() -> Component.translatable("diary.civmod.joined"));
        return params.size() < 2 ? joined : withAge(joined, params.get(1));
    }

    /**
     * Builds the text of the entry of a settler that was taken in: "I joined a settlement. <age of the settlement>".
     *
     * @param params the settlement's age in days
     * @return the text
     */
    public static Component newSettlementText(List<String> params) {
        Component joined = Component.translatable("diary.civmod.new_settlement");
        return params.isEmpty() ? joined : withAge(joined, params.get(0));
    }

    /** The days the settler's settlement has existed: none on the day of its founding, empty for a settler that counts from none. */
    private static String settlementAge(Settler settler) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return "";
        }
        return settler.getPast().chronicle().settlementDay(settler.getWork().eventDay(level)).map(day -> Long.toString(day - 1)).orElse("");
    }

    /** "<sentence> It has existed for 12 days.", with its own words for a settlement founded today or yesterday. */
    private static Component withAge(Component sentence, String days) {
        String form = switch (days) {
            case "" -> "";
            case "0" -> "today";
            case "1" -> "one";
            default -> "many";
        };
        return form.isEmpty() ? sentence : Component.translatable("diary.civmod.settlement_age." + form, sentence, days);
    }

    /**
     * Writes the entry of a settler that showed its favourite meal.
     *
     * @param settler the settler
     * @param item    the favourite meal's item id
     * @param reveal  how the favourite came out
     * @return the text of the entry, as {@link #favouriteMealText} builds it
     */
    public static Component favouriteMeal(Settler settler, Identifier item, Reveal reveal) {
        List<String> params = List.of(item.toString(), reveal.getSerializedName());
        add(settler, ModDiaryEntryTypes.FAVOURITE_MEAL.get(), params);
        return favouriteMealText(params);
    }

    /**
     * Builds the text of the favourite meal entry: "My favourite meal is Bread." when the settler told it, "I finally got to eat Bread, my
     * favourite meal." when it ate it first.
     *
     * @param params the item id and the way it came out, as {@link #favouriteMeal} wrote them
     * @return the text; empty for parameters that no version of the entry wrote
     */
    public static Component favouriteMealText(List<String> params) {
        Identifier id = params.size() == 2 ? Identifier.tryParse(params.get(0)) : null;
        if (id == null) {
            return Component.empty();
        }
        Component item = FavouriteMeal.name(id);
        return Arrays.stream(Reveal.values()).filter(reveal -> reveal.getSerializedName().equals(params.get(1))).findFirst()
                .<Component>map(reveal -> Component.translatable("diary.civmod.favourite_meal." + reveal.getSerializedName(), item))
                .orElse(Component.empty());
    }

    /**
     * Builds the text of the entry of a Researcher's surprise.
     *
     * @param params the improvement id and the job id
     * @return the text; empty for parameters that no version of the entry wrote
     */
    public static Component researchSurpriseText(List<String> params) {
        Identifier improvement = params.size() == 2 ? Identifier.tryParse(params.get(0)) : null;
        Identifier jobId = params.size() == 2 ? Identifier.tryParse(params.get(1)) : null;
        if (improvement == null || jobId == null) {
            return Component.empty();
        }
        return ModJobs.REGISTRY.getOptional(jobId)
                .<Component>map(job -> Component.translatable("diary.civmod.research_surprise", Improvement.name(improvement), job.indefiniteName()))
                .orElse(Component.empty());
    }

    private static boolean isPermanent(Identifier type) {
        return ModDiaryEntryTypes.REGISTRY.getOptional(type).map(DiaryEntryType::permanent).orElse(false);
    }
}
