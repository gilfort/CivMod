package com.gilfort.civmod.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSpawner;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the lines the Settlement Chronicle (vault {@code Systems/Chronicle.md}) keeps about who comes, is born, grows
 * up, dies and returns. Events that already have a test of their own assert their line there.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class PeopleChronicleGameTests {

    private static final BlockPos ANCHOR = new BlockPos(2, 1, 2);
    private static final Vec3 SETTLER_AT = new Vec3(4.5, 1.0, 4.5);
    /** The settlement of a test was founded this many days ago, so its lines read Day 5. */
    private static final int AGE_DAYS = 4;
    private static final long TODAY_NUMBER = AGE_DAYS + 1;

    private PeopleChronicleGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "settlement_chronicle_arrivals", PeopleChronicleGameTests::arrivals);
            register(helper, "settlement_chronicle_deaths", PeopleChronicleGameTests::deaths);
            register(helper, "settlement_chronicle_wording", PeopleChronicleGameTests::wording);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /**
     * @param type  the id path of the line type
     * @param day   the settlement day of the line
     * @param names the text parameters
     * @return a line as the chronicle keeps it
     */
    static SettlementEntry line(String type, long day, String... names) {
        return new SettlementEntry(CivMod.id(type), Arrays.asList(names), day);
    }

    /** @return the arrival line of a settler */
    static SettlementEntry arrived(Settler settler, long day) {
        return line("arrival", day, settler.getName().getString());
    }

    private static Settlement settlement(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        TestSettlements.foundedOn(settlement, DayClock.day(helper.getLevel()) - AGE_DAYS);
        return settlement;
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

    // ---------------------------------------------------------------- arrivals

    /**
     * A starting settler, a recruit and a homeless settler that is taken in each write their line. (A converted Villager and a
     * hired visitor are asserted in their own tests.)
     */
    private static void arrivals(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(level);
        BlockPos anchor = helper.absolutePos(ANCHOR);
        VillagerConversionGameTests.bed(helper, VillagerConversionGameTests.BED);

        List<Settler> settlers = new java.util.ArrayList<>(SettlerSpawner.arrive(level, data, settlement, anchor));
        helper.assertTrue(!settlers.isEmpty(), "Starting settlers arrived");
        List<SettlementEntry> expected = new java.util.ArrayList<>(settlers.stream().map(settler -> arrived(settler, TODAY_NUMBER)).toList());
        helper.assertTrue(settlement.chronicle().equals(expected), "The starting settlers: " + settlement.chronicle());

        Settler recruit = SettlerSpawner.recruit(level, data, settlement, anchor).orElseThrow(() -> helper.assertionException("No recruit"));
        settlers.add(recruit);
        expected.add(arrived(recruit, TODAY_NUMBER));
        helper.assertTrue(settlement.chronicle().equals(expected), "The recruit: " + settlement.chronicle());

        Settler homeless = handBuilt(helper);
        settlers.add(homeless);
        homeless.becomeHomeless();
        homeless.checkMembership(level);
        helper.assertTrue(homeless.getSettlementId() == settlement.id(), "Taken in");
        expected.add(arrived(homeless, TODAY_NUMBER));
        homeless.checkMembership(level);
        helper.assertTrue(settlement.chronicle().equals(expected), "The newcomer, once: " + settlement.chronicle());

        settlers.forEach(Settler::discard);
        helper.succeed();
    }

    // ---------------------------------------------------------------- deaths

    /**
     * A member that dies for good, here in the void, leaves a line on the day of its death. A settler without a settlement has no
     * chronicle to write to. (A death that leaves a corpse is asserted in the revival test, a death on a mission in the mission
     * test.)
     */
    private static void deaths(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper);
        SettlementData data = SettlementData.get(level);
        Settler member = handBuilt(helper);
        member.joinSettlement(data, settlement);
        Settler homeless = handBuilt(helper);
        homeless.becomeHomeless();
        String name = member.getName().getString();

        homeless.hurtServer(level, level.damageSources().fellOutOfWorld(), 1000.0F);
        helper.assertTrue(homeless.isDeadOrDying() && settlement.chronicle().isEmpty(), "A settler without a settlement: " + settlement.chronicle());
        member.hurtServer(level, level.damageSources().fellOutOfWorld(), 1000.0F);

        helper.assertTrue(member.isDeadOrDying() && !settlement.members().contains(member.getUUID()), "It died and left the settlement");
        helper.assertTrue(settlement.chronicle().equals(List.of(line("death", TODAY_NUMBER, name))), "The death: " + settlement.chronicle());
        helper.succeed();
    }

    // ---------------------------------------------------------------- wording

    /** Every line type of the people has words of its own, built from its parameters. */
    private static void wording(GameTestHelper helper) {
        List<SettlementEntryType> types = List.of(ModSettlementEntryTypes.ARRIVAL.get(), ModSettlementEntryTypes.BIRTH.get(),
                ModSettlementEntryTypes.GROWN_UP.get(), ModSettlementEntryTypes.DEATH.get(), ModSettlementEntryTypes.REVIVAL.get());
        for (SettlementEntryType type : types) {
            Component text = type.text().apply(List.of("Kim", "Berta", "Adam"));
            helper.assertTrue(text.getContents() instanceof TranslatableContents translatable && Language.getInstance().has(translatable.getKey()),
                    "A text of its own: " + text);
            helper.assertTrue(text.getString().contains("Kim"), "It names the settler: " + text.getString());
        }
        Component birth = ModSettlementEntryTypes.BIRTH.get().text().apply(List.of("Kim", "Berta", "Adam"));
        helper.assertTrue(birth.getString().equals("Kim was born. The parents are Berta and Adam."), "The birth: " + birth.getString());
        helper.succeed();
    }
}
