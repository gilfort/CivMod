package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.Lineage;
import com.gilfort.civmod.origin.OriginLine;
import com.gilfort.civmod.origin.Origins;
import com.gilfort.civmod.origin.Place;
import com.gilfort.civmod.origin.SettlerName;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.origin.SurnameType;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for what a child born in a settlement takes from its parents (vault {@code Systems/Children.md}): its surname,
 * origin, disposition and talent.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class FamilyGameTests {

    private static final BlockPos STAND = new BlockPos(2, 1, 7);
    /** The picks of {@link #picks} that make a son and a daughter. */
    private static final int SON = 0;
    private static final int DAUGHTER = 1;

    private FamilyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "family_surname", FamilyGameTests::surname);
            register(helper, "family_surname_missing", FamilyGameTests::surnameMissing);
            register(helper, "family_origin", FamilyGameTests::origin);
            register(helper, "family_disposition", FamilyGameTests::disposition);
            register(helper, "family_talent", FamilyGameTests::talent);
            register(helper, "family_window", FamilyGameTests::window);
            register(helper, "family_parent_death", FamilyGameTests::parentDeath);
            register(helper, "family_parent_death_unloaded", FamilyGameTests::parentDeathUnloaded);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A random source whose every {@code nextInt(bound)} is what {@code pick} makes of the bound. */
    private static RandomSource picks(IntUnaryOperator pick) {
        return new LegacyRandomSource(0L) {
            @Override
            public int nextInt(int bound) {
                return pick.applyAsInt(bound);
            }
        };
    }

    private static RandomSource picks(int pick) {
        return picks(bound -> pick % bound);
    }

    private static Settler parent(GameTestHelper helper, Settlement settlement, String first, Gender gender, SettlerName.Surname surname) {
        Settler parent = TestChildren.settler(helper, settlement, first, gender, STAND);
        parent.getPast().setOrigin(new SettlerOrigin(gender, Optional.of(new SettlerName(first, surname)), Place.somewhere(CivMod.id("plains")),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
        return parent;
    }

    private static SettlerName.Surname surname(SurnameType type, String param) {
        return new SettlerName.Surname(type, param, Optional.empty());
    }

    /** A newborn of the parents, given what a birth gives it, without the bed and the chat of a birth. */
    private static Settler newborn(GameTestHelper helper, Settlement settlement, Settler mother, Settler father, RandomSource random) {
        Settler child = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.EVENT);
        Origins.assignBorn(helper.getLevel(), child, settlement, new Origins.Parents(mother, father), random);
        return child;
    }

    private static SettlerName.Surname surnameOf(Settler settler) {
        return settler.getPast().origin().orElseThrow().name().orElseThrow().surname();
    }

    // ---------------------------------------------------------------- surname

    private static void surname(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        SettlerName.Surname fathers = surname(SurnameType.PATRONYMIC, "Odo");
        SettlerName.Surname mothers = surname(SurnameType.TRAIT, "civmod:stubborn");
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, mothers);
        Settler father = parent(helper, settlement, "Adam", Gender.MALE, fathers);

        Settler son = newborn(helper, settlement, mother, father, picks(SON));
        helper.assertTrue(surnameOf(son).equals(fathers), "A son takes the father's: " + surnameOf(son));
        helper.assertTrue(son.getName().getString().contains("Odo"), "It shows in his name: " + son.getName().getString());
        Settler daughter = newborn(helper, settlement, mother, father, picks(DAUGHTER));
        helper.assertTrue(surnameOf(daughter).equals(mothers), "A daughter takes the mother's: " + surnameOf(daughter));
        helper.succeed();
    }

    private static void surnameMissing(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        SettlerName.Surname trait = surname(SurnameType.TRAIT, "civmod:stubborn");
        Settler plainMother = parent(helper, settlement, "Berta", Gender.FEMALE, SettlerName.Surname.NONE);
        Settler plainFather = parent(helper, settlement, "Adam", Gender.MALE, SettlerName.Surname.NONE);
        Settler namedMother = parent(helper, settlement, "Carla", Gender.FEMALE, trait);
        Settler namedFather = parent(helper, settlement, "Dirk", Gender.MALE, trait);

        Settler son = newborn(helper, settlement, namedMother, plainFather, picks(SON));
        helper.assertTrue(surnameOf(son).equals(trait), "A father without one leaves the mother's: " + surnameOf(son));
        Settler daughter = newborn(helper, settlement, plainMother, namedFather, picks(DAUGHTER));
        helper.assertTrue(surnameOf(daughter).equals(trait), "A mother without one leaves the father's: " + surnameOf(daughter));

        // A "-son" name is no name for a daughter, nor a "-daughter" name for a son: the race rules roll one. The first
        // human rule is the patronymic for a man, made from the real father's first name.
        Settler mothersName = parent(helper, settlement, "Erna", Gender.FEMALE, surname(SurnameType.MATRONYMIC, "Frieda"));
        Settler unfit = newborn(helper, settlement, mothersName, plainFather, picks(SON));
        helper.assertTrue(surnameOf(unfit).equals(surname(SurnameType.PATRONYMIC, "Adam")), "No matronymic for a son: " + surnameOf(unfit));

        Settler rolled = newborn(helper, settlement, plainMother, plainFather, picks(SON));
        helper.assertTrue(surnameOf(rolled).equals(surname(SurnameType.PATRONYMIC, "Adam")), "Neither has one: " + surnameOf(rolled));
        Settler girl = newborn(helper, settlement, plainMother, plainFather, picks(DAUGHTER));
        helper.assertTrue(surnameOf(girl).type() != SurnameType.NONE && surnameOf(girl).type().allows(Gender.FEMALE),
                "A daughter's rolled name fits her: " + surnameOf(girl));
        helper.succeed();
    }

    // ---------------------------------------------------------------- origin

    private static Lineage lineage(Settler settler) {
        return settler.getPast().origin().orElseThrow().lineage().orElseThrow();
    }

    /** The child of a real birth: the first morning on which everything hits. */
    private static Settler birth(GameTestHelper helper, ChildGameTests.Couple couple) {
        VillagerConversionGameTests.bed(helper, ChildGameTests.FREE_BED);
        Children.morning(helper.getLevel(), couple.settlement(), DayClock.day(helper.getLevel()) + 1, MasteryRolls.always());
        return couple.settlement().members().stream().map(helper.getLevel()::getEntity)
                .filter(entity -> entity instanceof Settler settler && settler.isChild()).map(Settler.class::cast).findFirst()
                .orElseThrow();
    }

    private static void origin(GameTestHelper helper) {
        ChildGameTests.Couple couple = ChildGameTests.couple(helper);
        Settler child = birth(helper, couple);
        Component settlement = couple.settlement().displayName().plainCopy();

        Lineage lineage = lineage(child);
        helper.assertTrue(lineage.settlement().equals(settlement), "Born in " + lineage.settlement().getString());
        helper.assertTrue(lineage.mother().equals(couple.mother().getName()) && lineage.father().equals(couple.father().getName()),
                "The parents' names: " + lineage);
        helper.assertTrue(lineage.generation() == 2, "Its parents are of the first generation: " + lineage.generation());

        Component words = Component.translatable("origin.born", settlement.getString(), couple.mother().getName().getString(),
                couple.father().getName().getString(), Component.translatable("origin.generation.2"));
        DiaryEntry born = child.getPast().chronicle().entries().getFirst();
        Component entry = ModDiaryEntryTypes.REGISTRY.getValue(born.type()).text().apply(born.params());
        helper.assertTrue(entry.equals(words), "Its diary: " + entry);
        SettlerOrigin origin = child.getPast().origin().orElseThrow();
        helper.assertTrue(OriginLine.tellable(origin).equals(List.of(OriginLine.Slot.PLACE)), "It tells of its birth only");
        Component told = OriginLine.text(OriginLine.params(OriginLine.Slot.PLACE, origin, Optional.empty()));
        helper.assertTrue(told.equals(words), "In a talk: " + told);

        Settler grandchild = newborn(helper, couple.settlement(), child, couple.father(), picks(SON));
        helper.assertTrue(lineage(grandchild).generation() == 3, "One above the higher parent: " + lineage(grandchild).generation());

        Settler reloaded = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.LOAD);
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        child.saveWithoutId(output);
        reloaded.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
        helper.assertTrue(lineage(reloaded).equals(lineage), "Saved with it: " + lineage(reloaded));
        helper.succeed();
    }

    // ---------------------------------------------------------------- disposition

    private static void disposition(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        // A level 5 JobBlock caps nothing, so a parent's skill decides its tier.
        BlockPos jobBlock = NeedTierGameTests.place(helper, new BlockPos(5, 1, 1), ModJobs.LUMBERJACK.get(), 5);
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, SettlerName.Surname.NONE);
        Settler father = parent(helper, settlement, "Adam", Gender.MALE, SettlerName.Surname.NONE);
        mother.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), jobBlock));
        father.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), jobBlock));

        // Mother's tier, father's tier, lowest disposition the child can roll; half tiers round up.
        int[][] cases = {{1, 1, 1}, {2, 2, 1}, {1, 2, 1}, {2, 3, 2}, {3, 3, 2}, {1, 5, 2}, {3, 4, 3}, {4, 4, 3}, {5, 5, 3}};
        for (int[] tiers : cases) {
            setTier(mother, tiers[0]);
            setTier(father, tiers[1]);
            int lowest = lineage(newborn(helper, settlement, mother, father, picks(0))).disposition();
            int highest = lineage(newborn(helper, settlement, mother, father, picks(bound -> bound - 1))).disposition();
            helper.assertTrue(lowest == tiers[2] && highest == 5,
                    "Tiers " + tiers[0] + " and " + tiers[1] + " roll " + tiers[2] + " to 5, not " + lowest + " to " + highest);
        }
        NeedTierGameTests.end(helper, mother, jobBlock);
    }

    private static void setTier(Settler settler, int tier) {
        settler.getSkills().set(ModJobs.LUMBERJACK.get(), new SettlerSkills.Skill((tier - 1) * 20 + 1, 0));
        if (settler.getWork().needTier() != tier) {
            throw new IllegalStateException("Test setup: tier " + settler.getWork().needTier() + " instead of " + tier);
        }
    }

    // ---------------------------------------------------------------- talent

    private static void talent(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, SettlerName.Surname.NONE);
        Settler father = parent(helper, settlement, "Adam", Gender.MALE, SettlerName.Surname.NONE);
        // A newborn has an entry for every Job at the start; that is no training.
        mother.getSkills().set(ModJobs.MINER.get(), SettlerSkills.Skill.START);

        Settler none = newborn(helper, settlement, mother, father, picks(0));
        helper.assertTrue(Talent.talentJobs(none).isEmpty() && !Talent.favours(none, ModJobs.MINER.get()),
                "No parent ever trained a Job: " + Talent.talentJobs(none));

        // Neither parent holds a job: what it once trained counts.
        father.getSkills().set(ModJobs.LUMBERJACK.get(), new SettlerSkills.Skill(7, 0));
        father.getSkills().set(ModJobs.MINER.get(), new SettlerSkills.Skill(12, 0));
        Settler fathers = newborn(helper, settlement, mother, father, picks(0));
        helper.assertTrue(Talent.talentJobs(fathers).equals(List.of(ModJobs.MINER.get())),
                "Only the father has trained, his highest: " + Talent.talentJobs(fathers));
        helper.assertTrue(Talent.favours(fathers, ModJobs.MINER.get()) && !Talent.favours(fathers, ModJobs.LUMBERJACK.get()),
                "Its only talent");
        int exp = Talent.gainExp(fathers, ModJobs.MINER.get(), 100, 100).exp();
        helper.assertTrue(exp == 125, "25 % more EXP: " + exp);

        mother.getSkills().set(ModJobs.FISHERMAN.get(), new SettlerSkills.Skill(1, 5));
        helper.assertTrue(Talent.talentJobs(newborn(helper, settlement, mother, father, picks(0)))
                .equals(List.of(ModJobs.FISHERMAN.get())), "One parent at random: the mother, with EXP at level 1");
        helper.assertTrue(Talent.talentJobs(newborn(helper, settlement, mother, father, picks(bound -> bound - 1)))
                .equals(List.of(ModJobs.MINER.get())), "One parent at random: the father");

        mother.getSkills().set(ModJobs.FISHERMAN.get(), SettlerSkills.Skill.START);
        father.getSkills().set(ModJobs.LUMBERJACK.get(), new SettlerSkills.Skill(12, 0));
        List<Job> first = Talent.talentJobs(newborn(helper, settlement, mother, father, picks(0)));
        List<Job> last = Talent.talentJobs(newborn(helper, settlement, mother, father, picks(bound -> bound - 1)));
        helper.assertTrue(!first.equals(last), "A tie is random: " + first + " " + last);
        helper.succeed();
    }

    // ---------------------------------------------------------------- window

    private static void window(GameTestHelper helper) {
        ChildGameTests.Couple couple = ChildGameTests.couple(helper);
        Settler child = birth(helper, couple);

        List<Component> expected = List.of(Component.translatable("civmod.gui.settler.mother", couple.mother().getName()),
                Component.translatable("civmod.gui.settler.father", couple.father().getName()));
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        SettlerInfo.Person.STREAM_CODEC.encode(buffer, SettlerInfo.of(child).person());
        List<Component> lines = SettlerInfo.Person.STREAM_CODEC.decode(buffer).parentLines();
        helper.assertTrue(lines.equals(expected), "A child's parents: " + lines);

        long day = DayClock.day(helper.getLevel());
        for (int morning = 2; morning <= 8; morning++) {
            Children.morning(helper.getLevel(), couple.settlement(), day + morning, MasteryRolls.never());
        }
        helper.assertFalse(child.isChild(), "Grown up");
        helper.assertTrue(SettlerInfo.of(child).person().parentLines().isEmpty(), "A grown settler's window shows no parents");
        helper.assertTrue(SettlerInfo.of(couple.mother()).person().parentLines().isEmpty(), "Nor does one that was not born here");
        helper.succeed();
    }

    // ---------------------------------------------------------------- a parent dies

    /** A child that is not loaded when a parent dies reads of it once it is loaded again, dated with the day of the death. */
    private static void parentDeathUnloaded(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        ServerLevel level = helper.getLevel();
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, SettlerName.Surname.NONE);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, STAND, mother.getUUID(), UUID.randomUUID());
        Supplier<Settler> load = SchoolGameTests.unload(helper, child);
        long day = DayClock.day(level);
        TestSettlements.foundedOn(settlement, day - 5);

        mother.kill(level);
        helper.assertTrue(SchoolGameTests.savedAndLoaded(helper).dues().take(child.getUUID()).diary().size() == 1,
                "The entry survives a save");
        InnGameTests.setClock(level, day + 3, 2000);
        Settler back = load.get();
        back.checkMembership(level);

        List<Component> expected = List.of(Component.translatable("diary.civmod.mother_died", "Berta"));
        assertEntries(helper, back, expected);
        helper.assertTrue(back.getPast().chronicle().entries().getFirst().settlementDay().equals(Optional.of(6L)),
                "Dated with the day of the death: " + back.getPast().chronicle().entries());
        back.checkMembership(level);
        assertEntries(helper, back, expected);
        helper.succeed();
    }

    private static void parentDeath(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, SettlerName.Surname.NONE);
        Settler father = parent(helper, settlement, "Adam", Gender.MALE, SettlerName.Surname.NONE);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, STAND, mother.getUUID(), father.getUUID());
        Settler grown = TestChildren.settler(helper, settlement, "Lars", Gender.MALE, STAND);
        SettlementData.get(helper.getLevel()).births().add(grown.getUUID(), mother.getUUID(), father.getUUID(), 0,
                DayClock.day(helper.getLevel()));

        mother.kill(helper.getLevel());
        assertEntries(helper, child, List.of(Component.translatable("diary.civmod.mother_died", "Berta")));
        // A death on a mission.
        father.perish(helper.getLevel());
        assertEntries(helper, child, List.of(Component.translatable("diary.civmod.mother_died", "Berta"),
                Component.translatable("diary.civmod.father_died", "Adam")));
        helper.assertTrue(grown.getPast().chronicle().entries().isEmpty(), "A grown child gets none");
        helper.succeed();
    }

    private static void assertEntries(GameTestHelper helper, Settler settler, List<Component> expected) {
        List<Component> entries = settler.getPast().chronicle().entries().stream()
                .map(entry -> ModDiaryEntryTypes.REGISTRY.getValue(entry.type()).text().apply(entry.params())).toList();
        helper.assertTrue(entries.equals(expected), "The child's diary: " + entries);
    }
}
