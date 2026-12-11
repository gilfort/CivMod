package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.chronicle.Chronicle;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.GraveReading;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSpawner;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the settlement day (vault {@code Systems/Chronicle.md}): diaries and graves count their days from the founding of
 * the settlement. The tests move the founding into the past instead of moving the clock that all tests share.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlementDayGameTests {

    private static final BlockPos ANCHOR = new BlockPos(2, 1, 2);
    private static final Vec3 SETTLER_AT = new Vec3(2.5, 1.0, 2.5);

    private SettlementDayGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settlement_day_counts_from_founding", SettlementDayGameTests::countsFromFounding);
            register(helper, "settlement_day_none_without_settlement", SettlementDayGameTests::noneWithoutSettlement);
            register(helper, "settlement_day_new_settlement", SettlementDayGameTests::newSettlement);
            register(helper, "settlement_day_settlement_age_texts", SettlementDayGameTests::settlementAgeTexts);
            register(helper, "settlement_day_grave", SettlementDayGameTests::grave);
            register(helper, "settlement_day_old_save", SettlementDayGameTests::oldSave);
            register(helper, "settlement_day_old_member", SettlementDayGameTests::oldMember);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static long today(GameTestHelper helper) {
        return DayClock.day(helper.getLevel());
    }

    /** A settlement of its own, whose founding no other test sees. */
    private static Settlement standalone(GameTestHelper helper, SettlementData data) {
        return SettlementManager.placeCenter(data, helper.absolutePos(ANCHOR), ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN,
                helper.getLevel().getGameTime(), RandomSource.create(0L), SettlementManager.Listener.NONE).settlement().orElseThrow();
    }

    /** A hand-built Human settler that does not think and belongs to no settlement. */
    private static Settler handBuilt(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = helper.absoluteVec(SETTLER_AT);
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        return settler;
    }

    /** Writes a line into a diary, through the addon API, and gives it back. */
    private static DiaryEntry write(Settler settler) {
        CivModApi.addDiaryEntry(settler, ModDiaryEntryTypes.HOMELESS, List.of());
        return settler.getPast().chronicle().entries().getLast();
    }

    private static List<Optional<Long>> days(Settler settler) {
        return settler.getPast().chronicle().entries().stream().map(DiaryEntry::settlementDay).toList();
    }

    private static String key(Component text) {
        return text.getContents() instanceof TranslatableContents translatable ? translatable.getKey() : "not translatable: " + text;
    }

    private static Component newSettlementText(String age) {
        return ModDiaryEntryTypes.NEW_SETTLEMENT.get().text().apply(List.of(age));
    }

    /** A settlement of the level, as a settler's own membership check finds it. */
    private static Settlement inTheLevel(GameTestHelper helper, long foundingDay) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        TestSettlements.foundedOn(settlement, foundingDay);
        return settlement;
    }

    // ---------------------------------------------------------------- the days

    /** The founding is Day 1: a settlement founded four days ago is on Day 5, for the arrival entry and every later one. */
    private static void countsFromFounding(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        data.foundingDay(settlement, today(helper) - 4);
        List<Settler> settlers = SettlerSpawner.arrive(helper.getLevel(), data, settlement, helper.absolutePos(ANCHOR));
        try {
            Settler settler = settlers.getFirst();
            helper.assertTrue(days(settler).equals(List.of(Optional.of(5L))), "The arrival entry: " + days(settler));
            DiaryEntry later = write(settler);
            helper.assertTrue(later.settlementDay().equals(Optional.of(5L)), "A later entry: " + later);
            helper.succeed();
        } finally {
            settlers.forEach(Settler::discard);
        }
    }

    /** A settler that was never in a settlement has no day to count from: its entries carry no day number. */
    private static void noneWithoutSettlement(GameTestHelper helper) {
        Settler settler = handBuilt(helper);
        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        Settler visitor = SettlerSpawner.visitor(helper.getLevel(), settlement, helper.absolutePos(ANCHOR), UUID.randomUUID(), 1).orElseThrow();
        try {
            DiaryEntry entry = write(settler);
            helper.assertTrue(entry.settlementDay().isEmpty(), "A homeless settler: " + entry);
            helper.assertTrue(!days(visitor).isEmpty() && days(visitor).stream().allMatch(Optional::isEmpty), "A visitor: " + days(visitor));
            helper.succeed();
        } finally {
            settler.discard();
            visitor.discard();
        }
    }

    // ---------------------------------------------------------------- moving on

    /**
     * Written entries keep their number. A homeless settler still counts from its old settlement; once another takes it in, it counts
     * from that one's founding and says how long that has existed.
     */
    private static void newSettlement(GameTestHelper helper) {
        SettlementData oldData = new SettlementData();
        Settlement old = standalone(helper, oldData);
        oldData.foundingDay(old, today(helper) - 18);
        Settler settler = handBuilt(helper);
        try {
            settler.joinSettlement(oldData, old);
            write(settler);
            settler.becomeHomeless();
            write(settler);
            Settlement next = inTheLevel(helper, today(helper) - 11);

            settler.checkMembership(helper.getLevel());

            helper.assertTrue(settler.getSettlementId() == next.id(), "Taken in: " + settler.getSettlementId());
            DiaryEntry joining = settler.getPast().chronicle().entries().getLast();
            helper.assertTrue(joining.type().equals(CivMod.id("new_settlement")) && joining.params().equals(List.of("11")),
                    "It says it joined and how old the settlement is: " + joining);
            List<Optional<Long>> expected = List.of(Optional.of(19L), Optional.of(19L), Optional.of(19L), Optional.of(12L));
            helper.assertTrue(days(settler).equals(expected), "Old numbers stay, the new count starts: " + days(settler));
            settler.checkMembership(helper.getLevel());
            helper.assertTrue(days(settler).equals(expected), "Written once: " + days(settler));
            helper.succeed();
        } finally {
            settler.discard();
        }
    }

    /** The age has its own words for the day of the founding and the day after; entries from before keep their text. */
    private static void settlementAgeTexts(GameTestHelper helper) {
        helper.assertTrue(key(newSettlementText("0")).equals("diary.civmod.settlement_age.today"), "Today: " + newSettlementText("0"));
        helper.assertTrue(key(newSettlementText("1")).equals("diary.civmod.settlement_age.one"), "One day: " + newSettlementText("1"));
        helper.assertTrue(key(newSettlementText("12")).equals("diary.civmod.settlement_age.many"), "Days: " + newSettlementText("12"));
        Component hired = ModDiaryEntryTypes.JOINED.get().text().apply(List.of("", "12"));
        Object[] args = ((TranslatableContents) hired.getContents()).getArgs();
        helper.assertTrue(key(hired).equals("diary.civmod.settlement_age.many") && key((Component) args[0]).equals("diary.civmod.joined")
                && args[1].equals("12"), "A hired visitor's entry: " + hired);
        Component before = ModDiaryEntryTypes.JOINED.get().text().apply(List.of());
        helper.assertTrue(key(before).equals("diary.civmod.joined"), "An older entry: " + before);
        for (String key : List.of("diary.civmod.new_settlement", "diary.civmod.settlement_age.today", "diary.civmod.settlement_age.one",
                "diary.civmod.settlement_age.many", "civmod.gui.grave.died_undated")) {
            helper.assertTrue(Language.getInstance().has(key), "Missing text " + key);
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- the grave

    /** The grave numbers the day of the death like the diary does: founded four days ago, the settler died on Day 5. */
    private static void grave(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = inTheLevel(helper, today(helper) - 4);
        Settler settler = handBuilt(helper);
        settler.joinSettlement(SettlementData.get(level), settlement);
        settler.kill(level);

        Corpse corpse = level.getEntitiesOfClass(Corpse.class, new AABB(settler.blockPosition()).inflate(2)).stream().findFirst()
                .orElseThrow(() -> helper.assertionException("No corpse"));
        GraveReading reading = GraveReading.of(level, corpse.fallen().orElseThrow());
        corpse.discard();
        helper.assertTrue(reading.deathSettlementDay().equals(Optional.of(5L)), "Day of the death: " + reading);
        helper.succeed();
    }

    // ---------------------------------------------------------------- older saves

    /** An older save holds no founding day and its diaries a world day: those entries lose the number, the count starts now. */
    private static void oldSave(GameTestHelper helper) {
        var ops = helper.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag saved = new CompoundTag();
        saved.putString("type", "civmod:homeless");
        saved.putLong("day", 34L);
        DiaryEntry entry = DiaryEntry.CODEC.parse(ops, saved).getOrThrow();
        helper.assertTrue(entry.settlementDay().isEmpty(), "No number: " + entry);

        SettlementData data = new SettlementData();
        Settlement settlement = standalone(helper, data);
        helper.assertTrue(settlement.foundingDay().isEmpty(), "Not known yet: " + settlement.foundingDay());
        SettlementManager.morning(data, today(helper), SettlementManager.Listener.NONE);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        Optional<Long> founding = loaded.settlement(settlement.id()).orElseThrow().foundingDay();
        helper.assertTrue(founding.equals(Optional.of(today(helper))), "The day it was first loaded, and it is saved: " + founding);
        helper.succeed();
    }

    /** A member from an older save counts from its settlement's founding without writing an entry about joining. */
    private static void oldMember(GameTestHelper helper) {
        Settlement settlement = inTheLevel(helper, today(helper) - 7);
        Settler settler = handBuilt(helper);
        try {
            settler.joinSettlement(SettlementData.get(helper.getLevel()), settlement);
            settler.getPast().setChronicle(Chronicle.EMPTY);

            settler.checkMembership(helper.getLevel());

            helper.assertTrue(days(settler).isEmpty(), "No entry: " + days(settler));
            helper.assertTrue(write(settler).settlementDay().equals(Optional.of(8L)), "Counts from the founding: " + days(settler));
            helper.succeed();
        } finally {
            settler.discard();
        }
    }
}
