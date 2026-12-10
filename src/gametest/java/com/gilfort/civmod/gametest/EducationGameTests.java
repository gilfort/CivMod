package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSpawner;
import com.gilfort.civmod.origin.Education;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.Lineage;
import com.gilfort.civmod.origin.Place;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModAttachments;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.google.gson.JsonParser;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.villager.Villager;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of education (vault {@code Systems/Children.md}, {@code Systems/JobSkill Level.md}): the roll after a counted
 * school day, the level recruits arrive with, its EXP bonus and what the settler window shows.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class EducationGameTests {

    private static final BlockPos SPOT = new BlockPos(2, 1, 2);
    private static final BlockPos CENTER = new BlockPos(1, 1, 1);
    private static final BlockPos BED = new BlockPos(5, 1, 5);
    private static final BlockPos VILLAGER = new BlockPos(2, 1, 3);
    /** Arrivals after which each of the three levels has shown up: one stays away about once in 10^10 runs. */
    private static final int MOST_ARRIVALS = 60;
    /** High enough that no test reaches it. */
    private static final int SKILL_CAP = 100;

    private EducationGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "education_school_roll", EducationGameTests::schoolRoll);
            register(helper, "education_roll_chance", EducationGameTests::rollChance);
            register(helper, "education_data_pack", EducationGameTests::dataPack);
            register(helper, "education_exp_bonus", EducationGameTests::expBonus);
            register(helper, "education_exp_with_talent", EducationGameTests::expWithTalent);
            register(helper, "education_arrival_pilgrim", EducationGameTests::pilgrim);
            register(helper, "education_arrival_converted", EducationGameTests::converted);
            register(helper, "education_arrival_hired", EducationGameTests::hired);
            register(helper, "education_arrival_none", EducationGameTests::startersAndEggs);
            register(helper, "education_window", EducationGameTests::window);
            register(helper, "education_save_load", EducationGameTests::saveLoad);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A child that sat in class long enough today, on a seat of its own. */
    private static Settler schooled(GameTestHelper helper, Settlement settlement, String name, int seat) {
        return SchoolGameTests.lessons(helper, settlement, name, seat, SchoolGameTests.LONG_ENOUGH);
    }

    private static void born(Settler settler, int disposition) {
        settler.getPast().setOrigin(new SettlerOrigin(Gender.FEMALE, Optional.empty(), Place.somewhere(CivMod.id("plains")), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(new Lineage(Component.literal("Home"),
                        Component.literal("Eva"), Component.literal("Bo"), 2, disposition, Optional.empty()))));
    }

    private static int level(Settler settler) {
        return settler.getPast().education();
    }

    private static Settler adult(GameTestHelper helper, Settlement settlement, String name, int education) {
        Settler settler = TestChildren.settler(helper, settlement, name, Gender.MALE, SPOT);
        settler.setNoAi(true);
        settler.getPast().setEducation(education);
        return settler;
    }

    /** The EXP of a number of actions of 1 base EXP each, as the Lumberjack earns them. */
    private static int earned(Settler settler, int actions) {
        int exp = 0;
        for (int i = 0; i < actions; i++) {
            exp += Talent.gainExp(settler, ModJobs.LUMBERJACK.get(), 1, SKILL_CAP).exp();
        }
        return exp;
    }

    // ---------------------------------------------------------------- the school roll

    /**
     * A counted school day rolls once: with the 5 % minimum a roll just below raises the level by 1 and one at 5 % does not.
     * A day that does not count rolls nothing, and 5 is the highest level.
     */
    private static void schoolRoll(GameTestHelper helper) {
        SchoolGameTests.quietly(helper, () -> {
            Settlement settlement = SchoolGameTests.classroom(helper);
            SchoolGameTests.teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            Settler kim = schooled(helper, settlement, "Kim", 3);
            Settler mia = schooled(helper, settlement, "Mia", 4);
            Settler ben = SchoolGameTests.lessons(helper, settlement, "Ben", 5, SchoolGameTests.TOO_SHORT);
            Settler eve = schooled(helper, settlement, "Eve", 6);
            helper.assertTrue(level(kim) == 0, "A child starts without education");

            kim.getWork().endSchoolDay(level, MasteryRolls.scripted(0.049));
            helper.assertTrue(level(kim) == 1, "A roll below 5 % raises the level: " + level(kim));
            kim.getWork().endSchoolDay(level, MasteryRolls.scripted(MasteryRolls.HIT));
            helper.assertTrue(level(kim) == 1, "A day is rolled once: " + level(kim));

            mia.getWork().endSchoolDay(level, MasteryRolls.scripted(0.05));
            helper.assertTrue(level(mia) == 0, "A roll at 5 % misses: " + level(mia));

            ben.getWork().endSchoolDay(level, MasteryRolls.scripted(MasteryRolls.HIT));
            helper.assertTrue(level(ben) == 0, "A day that does not count has no roll: " + level(ben));

            eve.getPast().setEducation(Education.MAX_LEVEL);
            eve.getWork().endSchoolDay(level, MasteryRolls.scripted(MasteryRolls.HIT));
            helper.assertTrue(level(eve) == 5, "5 is the highest level: " + level(eve));
        });
    }

    /** The chance is Teacher level x disposition x 0.2 %: a level 10 Teacher gives a child of disposition 5 10 %. */
    private static void rollChance(GameTestHelper helper) {
        SchoolGameTests.quietly(helper, () -> {
            Settlement settlement = SchoolGameTests.classroom(helper);
            Settler teacher = SchoolGameTests.teacher(helper, settlement);
            teacher.getSkills().set(ModJobs.TEACHER.get(), new SettlerSkills.Skill(10, 0));
            ServerLevel level = helper.getLevel();
            Settler kim = schooled(helper, settlement, "Kim", 4);
            Settler mia = schooled(helper, settlement, "Mia", 5);
            born(kim, 5);
            born(mia, 5);

            kim.getWork().endSchoolDay(level, MasteryRolls.scripted(0.099));
            mia.getWork().endSchoolDay(level, MasteryRolls.scripted(0.101));

            helper.assertTrue(level(kim) == 1, "Below 10 %: " + level(kim));
            helper.assertTrue(level(mia) == 0, "Above 10 %: " + level(mia));
        });
    }

    /** The factor and the minimum of the roll come from the data pack. */
    private static void dataPack(GameTestHelper helper) {
        ChildRules read = ChildRules.merge(List.of(JsonParser.parseString(
                "{\"education_percent_per_point\": 1.5, \"education_min_percent\": 30}")));
        helper.assertTrue(read.schoolRoll().equals(new ChildRules.SchoolRoll(1.5, 30.0)), "Read from the file: " + read);
        helper.assertTrue(read.schoolRoll().chance(10, 4) == 0.6, "10 x 4 x 1.5 %: " + read.schoolRoll().chance(10, 4));
        helper.assertTrue(ChildRules.FALLBACK.schoolRoll().equals(new ChildRules.SchoolRoll(0.2, 5.0)),
                "0.2 % and 5 % without a file: " + ChildRules.FALLBACK);

        SchoolGameTests.quietly(helper, () -> {
            ChildRules was = ChildRules.get();
            try {
                ChildRules.use(read);
                Settlement settlement = SchoolGameTests.classroom(helper);
                SchoolGameTests.teacher(helper, settlement);
                Settler kim = schooled(helper, settlement, "Kim", 4);

                kim.getWork().endSchoolDay(helper.getLevel(), MasteryRolls.scripted(0.29));

                helper.assertTrue(level(kim) == 1, "Below the minimum of the file: " + level(kim));
            } finally {
                ChildRules.use(was);
            }
        });
    }

    // ---------------------------------------------------------------- EXP

    /** Each level gives 10 % more skill EXP, at most 50 %, also for actions worth 1 EXP. */
    private static void expBonus(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);

        int none = earned(adult(helper, settlement, "Ada", 0), 100);
        int one = earned(adult(helper, settlement, "Bo", 1), 100);
        int five = earned(adult(helper, settlement, "Cy", 5), 100);

        helper.assertTrue(none == 100, "Without education the plain EXP: " + none);
        helper.assertTrue(one == 110, "+10 % at level 1: " + one);
        helper.assertTrue(five == 150, "+50 % at level 5: " + five);
        helper.succeed();
    }

    /** Education and talent add up: 25 % and 50 % make 75 %. */
    private static void expWithTalent(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler gifted = adult(helper, settlement, "Ada", 5);
        gifted.getPast().setOrigin(new SettlerOrigin(Gender.MALE, Optional.empty(), Place.somewhere(CivMod.id("plains")), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(new Lineage(Component.literal("Home"),
                        Component.literal("Eva"), Component.literal("Bo"), 2, 1, Optional.of(ModJobs.LUMBERJACK.get().id())))));

        int exp = earned(gifted, 100);

        helper.assertTrue(exp == 175, "Talent and education add up: " + exp);
        helper.succeed();
    }

    // ---------------------------------------------------------------- arrivals

    /**
     * Lets settlers arrive one after the other until each level from 0 to 2 has shown up. Each leaves again, so the next
     * finds the bed free.
     */
    private static void assertArrivalLevels(GameTestHelper helper, Supplier<Settler> arrival) {
        Set<Integer> seen = new TreeSet<>();
        for (int i = 0; i < MOST_ARRIVALS && seen.size() < 3; i++) {
            Settler settler = arrival.get();
            seen.add(level(settler));
            settler.perish(helper.getLevel());
        }
        helper.assertTrue(seen.equals(Set.of(0, 1, 2)), "Recruits arrive with 0 to 2: " + seen);
        helper.succeed();
    }

    /** The Priest's pilgrim. */
    private static void pilgrim(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        VillagerConversionGameTests.bed(helper, BED);
        ServerLevel level = helper.getLevel();

        assertArrivalLevels(helper, () -> SettlerSpawner.recruit(level, SettlementData.get(level), settlement, helper.absolutePos(CENTER))
                .orElseThrow(() -> helper.assertionException("No pilgrim came")));
    }

    /** A converted Villager. */
    private static void converted(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        VillagerConversionGameTests.bed(helper, BED);
        ServerLevel level = helper.getLevel();

        assertArrivalLevels(helper, () -> {
            Villager villager = VillagerConversionGameTests.villager(helper, VILLAGER);
            VillagerConversionGameTests.convert(helper, villager);
            villager.setData(ModAttachments.CONVERSION, villager.getData(ModAttachments.CONVERSION).withDue(level.getGameTime()));
            // The tick that finishes the conversion, without waiting for it.
            NeoForge.EVENT_BUS.post(new EntityTickEvent.Post(villager));
            return VillagerConversionGameTests.settlerNear(helper, settlement, villager.position())
                    .orElseThrow(() -> helper.assertionException("The Villager did not convert"));
        });
    }

    /** A hired visitor: it has no level while it visits. */
    private static void hired(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        ServerLevel level = helper.getLevel();

        assertArrivalLevels(helper, () -> {
            Settler visitor = SettlerSpawner.visitor(level, settlement, helper.absolutePos(CENTER), UUID.randomUUID(), 1)
                    .orElseThrow(() -> helper.assertionException("No visitor came"));
            helper.assertTrue(level(visitor) == 0, "A visitor has no education yet: " + level(visitor));
            visitor.becomeSettler(SettlementData.get(level), settlement);
            return visitor;
        });
    }

    /** Starting settlers and a settler from a spawn egg have none. */
    private static void startersAndEggs(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        ServerLevel level = helper.getLevel();

        List<Settler> starters = SettlerSpawner.arrive(level, SettlementData.get(level), settlement, helper.absolutePos(CENTER));
        Settler hatched = ModEntityTypes.SETTLER.get().spawn(level, helper.absolutePos(VILLAGER), EntitySpawnReason.SPAWN_ITEM_USE);

        helper.assertTrue(!starters.isEmpty() && starters.stream().allMatch(settler -> level(settler) == 0),
                "Starting settlers have none: " + starters.stream().map(EducationGameTests::level).toList());
        helper.assertTrue(hatched != null && hatched.getPast().origin().isPresent() && level(hatched) == 0, "A spawn egg gives none");
        hatched.discard();
        starters.forEach(Settler::discard);
        helper.succeed();
    }

    // ---------------------------------------------------------------- the window and the save

    /** What the window of a settler gets, after the trip to the client. */
    private static SettlerInfo.Person shown(GameTestHelper helper, Settler settler) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        SettlerInfo.Person.STREAM_CODEC.encode(buffer, SettlerInfo.of(settler).person());
        return SettlerInfo.Person.STREAM_CODEC.decode(buffer);
    }

    private static Component educationLine(int level) {
        return Component.translatable("civmod.gui.settler.education", level, 5);
    }

    /**
     * The Overview tab names the education level of a child and of a grown settler. The natural disposition is a mouse-over on
     * it, only for a settler born here. A visitor has no such line.
     */
    private static void window(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        ServerLevel level = helper.getLevel();
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, SPOT);
        born(child, 4);
        child.getPast().setEducation(2);
        Settler grown = adult(helper, settlement, "Mia", 3);
        born(grown, 1);
        Settler recruit = adult(helper, settlement, "Ben", 0);
        Settler visitor = SettlerSpawner.visitor(level, settlement, helper.absolutePos(CENTER), UUID.randomUUID(), 1)
                .orElseThrow(() -> helper.assertionException("No visitor came"));

        SettlerInfo.Person pupil = shown(helper, child);
        helper.assertTrue(pupil.educationLine().equals(Optional.of(educationLine(2))), "A child's level: " + pupil.educationLine());
        helper.assertTrue(pupil.dispositionTooltip().equals(Optional.of(
                Component.translatable("civmod.gui.settler.disposition", 4, 5))), "Its disposition: " + pupil.dispositionTooltip());
        SettlerInfo.Person born = shown(helper, grown);
        helper.assertTrue(born.educationLine().equals(Optional.of(educationLine(3))) && born.dispositionTooltip().isPresent(),
                "A grown settler born here shows both: " + born);
        SettlerInfo.Person outsider = shown(helper, recruit);
        helper.assertTrue(outsider.educationLine().equals(Optional.of(educationLine(0))), "Everyone has a level: " + outsider);
        helper.assertTrue(outsider.dispositionTooltip().isEmpty(), "Without a birth here no disposition: " + outsider);
        helper.assertTrue(shown(helper, visitor).educationLine().isEmpty(), "A visitor shows none");
        visitor.discard();
        helper.succeed();
    }

    /** The level stays through a reload, which is also how a revived settler comes back. */
    private static void saveLoad(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler settler = adult(helper, settlement, "Ada", 4);

        Settler copy = SchoolGameTests.reloaded(helper, settler);

        helper.assertTrue(level(copy) == 4, "Kept: " + level(copy));
        helper.succeed();
    }
}
