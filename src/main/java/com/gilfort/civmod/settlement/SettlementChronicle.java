package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * Writes into the Settlement Chronicle (vault {@code Systems/Chronicle.md}): the third-person lines of a settlement's milestones,
 * kept with the settlement and read at its Administrator. Every line is written on an event, never on a tick, and silently. The
 * chronicle keeps every line and goes when the settlement dissolves. The public way in for addons is
 * {@link com.gilfort.civmod.api.CivModApi#addSettlementEntry}.
 */
public final class SettlementChronicle {

    /** The founding is Day 1. */
    private static final long FOUNDING_DAY_NUMBER = 1L;

    private SettlementChronicle() {
    }

    /**
     * Writes a line. The lines stand by their day, so one written late, as in catch-up, goes before those of later days.
     *
     * @param data       the settlement data
     * @param settlement the settlement
     * @param type       the type of the line, registered in the {@code civmod:settlement_entry_type} registry
     * @param params     the text parameters of the type
     * @param day        the clock day ({@link DayClock}) the event happened on, which need not be today
     */
    public static void write(SettlementData data, Settlement settlement, SettlementEntryType type, List<String> params, long day) {
        Identifier id = ModSettlementEntryTypes.REGISTRY.getKey(type);
        if (id == null) {
            throw new IllegalArgumentException("A settlement entry type must be registered before it is used: " + type);
        }
        long number = DayClock.settlementDay(data.foundingDay(settlement, day), day);
        List<SettlementEntry> lines = new ArrayList<>(settlement.chronicle());
        int at = lines.size();
        while (at > 0 && lines.get(at - 1).day() > number) {
            at--;
        }
        lines.add(at, new SettlementEntry(id, params, number));
        replace(data, settlement, lines);
    }

    /**
     * Writes a line about what happens now to the settlement of a settler. For a settler that is being caught up, "now" is the
     * simulated day ({@link com.gilfort.civmod.job.SettlerWork#eventDay}).
     *
     * @param settler a loaded settler
     * @param type    the type of the line
     * @param params  the text parameters of the type
     * @return whether the line was written: only on the server and for a settler that has a settlement
     */
    public static boolean write(Settler settler, SettlementEntryType type, List<String> params) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return false;
        }
        SettlementData data = SettlementData.get(level);
        Optional<Settlement> settlement = data.settlement(settler.getSettlementId());
        settlement.ifPresent(own -> write(data, own, type, params, settler.getWork().eventDay(level)));
        return settlement.isPresent();
    }

    /**
     * Writes a line about a settler that has its name as the only text parameter, such as "Kim died.", dated like
     * {@link #write(Settler, SettlementEntryType, List)}.
     *
     * @param settler a loaded settler
     * @param type    the type of the line
     */
    public static void writeNamed(Settler settler, SettlementEntryType type) {
        write(settler, type, List.of(settler.getName().getString()));
    }

    /**
     * Writes the line of a founding. The founder is not known yet at this point, see {@link #nameFounder}.
     *
     * @param data       the settlement data
     * @param settlement the settlement just founded
     */
    static void founded(SettlementData data, Settlement settlement) {
        replace(data, settlement, List.of(new SettlementEntry(ModSettlementEntryTypes.FOUNDING.getId(), List.of(), FOUNDING_DAY_NUMBER)));
    }

    /**
     * Names the player who founded a settlement in its founding line.
     *
     * @param data       the settlement data
     * @param settlement the settlement
     * @param founder    the player's name
     */
    static void nameFounder(SettlementData data, Settlement settlement, String founder) {
        replace(data, settlement, settlement.chronicle().stream()
                .map(line -> line.type().equals(ModSettlementEntryTypes.FOUNDING.getId())
                        ? new SettlementEntry(line.type(), List.of(founder), line.day()) : line)
                .toList());
    }

    /**
     * Builds the founding line: "Alex founded the settlement.", without a founder "The settlement was founded.".
     *
     * @param params the founder's name, empty when no player founded the settlement
     * @return the text
     */
    public static Component foundingText(List<String> params) {
        return params.isEmpty() ? Component.translatable("settlement_chronicle.civmod.founding")
                : Component.translatable("settlement_chronicle.civmod.founding_by", params.getFirst());
    }

    /**
     * Builds the line of a week: "A good week began for the Lumberjack: 7 days.".
     *
     * @param path   the path of the line type
     * @param params the Job id and the days the week lasts
     * @return the text
     */
    public static Component weekText(String path, List<String> params) {
        Identifier job = Identifier.parse(params.getFirst());
        return Component.translatable("settlement_chronicle.civmod." + path,
                Component.translatable("job." + job.getNamespace() + "." + job.getPath()), params.get(1));
    }

    /** Only the save is marked: no client keeps the lines, it asks for them. */
    private static void replace(SettlementData data, Settlement settlement, List<SettlementEntry> lines) {
        settlement.setHistory(settlement.history().withChronicle(lines));
        data.setDirty();
    }
}
