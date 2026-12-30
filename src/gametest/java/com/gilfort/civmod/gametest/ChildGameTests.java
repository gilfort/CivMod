package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.npc.SettlerRevival;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.AutoAssignment;
import com.gilfort.civmod.settlement.Birth;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for children (vault {@code Systems/Children.md}): the birth roll of a couple, childhood and growing up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ChildGameTests {

    private static final BlockPos JOB_BLOCK = new BlockPos(1, 1, 1);
    private static final BlockPos FATHERS_BED = new BlockPos(3, 1, 3);
    private static final BlockPos MOTHERS_BED = new BlockPos(4, 1, 3);
    /** Two blocks from the mother's bed, three from the father's. */
    static final BlockPos FREE_BED = new BlockPos(6, 1, 3);
    private static final BlockPos SECOND_FREE_BED = new BlockPos(8, 1, 3);
    private static final BlockPos CAMPFIRE = new BlockPos(4, 1, 6);
    private static final BlockPos STAND = new BlockPos(2, 1, 7);

    private ChildGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "child_birth", ChildGameTests::birth);
            register(helper, "child_daughter", ChildGameTests::daughter);
            register(helper, "child_birth_roll", ChildGameTests::birthRoll);
            register(helper, "child_bed_at_either_parent", ChildGameTests::bedAtEitherParent);
            register(helper, "child_birth_once_per_day", ChildGameTests::birthOncePerDay);
            register(helper, "child_needs_missing", ChildGameTests::needsMissing);
            register(helper, "child_parent_away", ChildGameTests::parentAway);
            register(helper, "child_pause", ChildGameTests::pause);
            register(helper, "child_limit_and_switch", ChildGameTests::limitAndSwitch);
            register(helper, "child_grows_up", ChildGameTests::growsUp);
            register(helper, "child_takes_no_job", ChildGameTests::takesNoJob);
            register(helper, "child_relatives", ChildGameTests::relatives);
            register(helper, "child_window", ChildGameTests::window);
            register(helper, "child_save_load", ChildGameTests::saveLoad);
            register(helper, "child_death_and_revival", ChildGameTests::deathAndRevival);
            register(helper, "child_live_morning", ChildGameTests::liveMorning);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A couple with its two beds and a hearth, so both miss nothing; no free bed. */
    record Couple(Settlement settlement, Settler mother, Settler father) {
    }

    static Couple couple(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        helper.setBlock(CAMPFIRE, Blocks.CAMPFIRE);
        Settler father = parent(helper, settlement, "Adam", Gender.MALE, FATHERS_BED);
        Settler mother = parent(helper, settlement, "Berta", Gender.FEMALE, MOTHERS_BED);
        return new Couple(settlement, mother, father);
    }

    private static Settler parent(GameTestHelper helper, Settlement settlement, String name, Gender gender, BlockPos bed) {
        Settler parent = TestChildren.settler(helper, settlement, name, gender, STAND);
        parent.setNoAi(true);
        claim(helper, settlement, parent, VillagerConversionGameTests.bed(helper, bed));
        return parent;
    }

    static void claim(GameTestHelper helper, Settlement settlement, Settler settler, BlockPos head) {
        SettlerBeds.claim(helper.getLevel(), SettlementData.get(helper.getLevel()), settlement, settler.getUUID(), head);
    }

    /** Every roll hits or misses by {@code roll}; every pick takes {@code pick}. */
    private static RandomSource rolls(double roll, int pick) {
        return new LegacyRandomSource(0L) {
            @Override
            public double nextDouble() {
                return roll;
            }

            @Override
            public int nextInt(int bound) {
                return pick % bound;
            }
        };
    }

    private static long today(GameTestHelper helper) {
        return DayClock.day(helper.getLevel());
    }

    /** The morning that many days from now. */
    private static void morning(GameTestHelper helper, Settlement settlement, int days, RandomSource random) {
        Children.morning(helper.getLevel(), settlement, today(helper) + days, random);
    }

    private static List<Settler> children(GameTestHelper helper, Settlement settlement) {
        return settlement.members().stream().map(helper.getLevel()::getEntity)
                .filter(entity -> entity instanceof Settler settler && settler.isChild()).map(Settler.class::cast).toList();
    }

    private static void assertChildren(GameTestHelper helper, Settlement settlement, int expected, String when) {
        helper.assertTrue(children(helper, settlement).size() == expected, when + ": children " + children(helper, settlement));
    }

    private static Birth record(GameTestHelper helper, Settler child) {
        return SettlementData.get(helper.getLevel()).births().of(child.getUUID()).orElseThrow();
    }

    private static List<String> diary(Settler settler) {
        return settler.getPast().chronicle().entries().stream().map(DiaryEntry::type).map(id -> id.getPath()).toList();
    }

    private static List<Component> listen(GameTestHelper helper) {
        List<Component> chat = new ArrayList<>();
        TestPlayers.add(helper, Vec3.atCenterOf(helper.absolutePos(STAND)), chat::add);
        return chat;
    }

    // ---------------------------------------------------------------- birth

    private static void birth(GameTestHelper helper) {
        Couple couple = couple(helper);
        BlockPos free = VillagerConversionGameTests.bed(helper, FREE_BED);
        List<Component> chat = listen(helper);
        TestSettlements.foundedOn(couple.settlement(), today(helper) - 4);

        morning(helper, couple.settlement(), 1, rolls(MasteryRolls.HIT, 0));

        assertChildren(helper, couple.settlement(), 1, "A hit");
        Settler child = children(helper, couple.settlement()).getFirst();
        Birth birth = record(helper, child);
        helper.assertTrue(birth.mother().equals(couple.mother().getUUID()) && birth.father().equals(couple.father().getUUID()),
                "Its parents: " + birth);
        helper.assertTrue(birth.daysLeft() == 7, "Its childhood: " + birth);
        helper.assertTrue(couple.settlement().bedOf(child.getUUID()).equals(java.util.Optional.of(free)),
                "It claims the free bed: " + couple.settlement().bedOf(child.getUUID()));
        helper.assertTrue(child.blockPosition().equals(free), "It appears there: " + child.blockPosition() + " not " + free);
        SettlerOrigin origin = child.getPast().origin().orElseThrow();
        helper.assertTrue(origin.gender() == Gender.MALE, "The first pick is a son: " + origin);
        String first = origin.name().orElseThrow().first();
        helper.assertTrue(!first.isEmpty() && child.getName().getString().contains(first), "Its first name: " + child.getName().getString());
        helper.assertTrue(child.getRace().equals(couple.mother().getRace()), "Its parents' race: " + child.getRace());
        helper.assertTrue(child.getJobs().isEmpty(), "No job: " + child.getJobs());
        ModJobs.REGISTRY.forEach(job -> helper.assertTrue(child.getSkills().get(job).level() == 1, "Level 1 in " + job.displayName()));
        Component born = Component.translatable("civmod.child.born", child.getName(), couple.mother().getName(), couple.father().getName());
        helper.assertTrue(chat.contains(born), "The chat names parents and child: " + chat);
        helper.assertTrue(diary(child).contains("born"), "The child's diary: " + diary(child));
        helper.assertTrue(diary(couple.mother()).contains("child_born"), "The mother's diary: " + diary(couple.mother()));
        helper.assertTrue(diary(couple.father()).contains("child_born"), "The father's diary: " + diary(couple.father()));
        List<SettlementEntry> lines = List.of(PeopleChronicleGameTests.line("birth", 5, child.getName().getString(),
                couple.mother().getName().getString(), couple.father().getName().getString()));
        helper.assertTrue(couple.settlement().chronicle().equals(lines), "The settlement chronicle: " + couple.settlement().chronicle());
        helper.succeed();
    }

    private static void daughter(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);

        morning(helper, couple.settlement(), 1, rolls(MasteryRolls.HIT, 1));

        assertChildren(helper, couple.settlement(), 1, "A hit");
        Gender gender = children(helper, couple.settlement()).getFirst().getPast().origin().orElseThrow().gender();
        helper.assertTrue(gender == Gender.FEMALE, "The second pick is a daughter: " + gender);
        helper.succeed();
    }

    private static void birthRoll(GameTestHelper helper) {
        Couple couple = couple(helper);

        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "No free bed");

        // Eleven blocks from the nearer bed, the father's.
        VillagerConversionGameTests.bed(helper, FATHERS_BED.west(11));
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "A free bed 11 blocks away");

        // The nearer one to the mother's bed is taken, although the other comes first from the father's.
        VillagerConversionGameTests.bed(helper, new BlockPos(1, 1, 3));
        BlockPos nearMother = VillagerConversionGameTests.bed(helper, FREE_BED);
        morning(helper, couple.settlement(), 3, MasteryRolls.scripted(0.15));
        assertChildren(helper, couple.settlement(), 0, "A roll of 0.15 misses the 15 % chance");
        morning(helper, couple.settlement(), 4, MasteryRolls.scripted(0.149));
        assertChildren(helper, couple.settlement(), 1, "A roll below 0.15");
        Settler child = children(helper, couple.settlement()).getFirst();
        helper.assertTrue(couple.settlement().bedOf(child.getUUID()).equals(java.util.Optional.of(nearMother)),
                "The bed nearest the mother's: " + couple.settlement().bedOf(child.getUUID()));
        helper.succeed();
    }

    private static void bedAtEitherParent(GameTestHelper helper) {
        Couple couple = couple(helper);
        // Ten blocks from the father's bed, eleven from the mother's.
        BlockPos free = VillagerConversionGameTests.bed(helper, FATHERS_BED.west(10));

        morning(helper, couple.settlement(), 1, MasteryRolls.always());

        assertChildren(helper, couple.settlement(), 1, "A free bed within 10 blocks of the father's");
        Settler child = children(helper, couple.settlement()).getFirst();
        helper.assertTrue(couple.settlement().bedOf(child.getUUID()).equals(java.util.Optional.of(free)), "Its bed");
        helper.succeed();
    }

    private static void needsMissing(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        int fed = couple.father().getFood().level();

        couple.father().getFood().setLevel(0);
        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "The father is hungry");
        couple.father().getFood().setLevel(fed);

        couple.mother().getFood().setLevel(0);
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "The mother is hungry");
        couple.mother().getFood().setLevel(fed);

        helper.setBlock(CAMPFIRE, Blocks.AIR);
        morning(helper, couple.settlement(), 3, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "No hearth");

        helper.setBlock(CAMPFIRE, Blocks.CAMPFIRE);
        morning(helper, couple.settlement(), 4, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "Nothing missing");
        helper.succeed();
    }

    private static void parentAway(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);

        couple.mother().getFood().startForaging(today(helper));
        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "The mother forages");

        couple.mother().getFood().endForaging();
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "She is back");
        helper.succeed();
    }

    /** The births of a day are rolled once, also when the time is turned back and the day comes again. */
    private static void birthOncePerDay(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        morning(helper, couple.settlement(), 2, MasteryRolls.never());
        SettlementData saved = SchoolGameTests.savedAndLoaded(helper);
        helper.assertFalse(saved.claimBirthDay(saved.settlement(couple.settlement().id()).orElseThrow(), today(helper) + 2),
                "A save keeps the day");

        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 0, "These days have had their births");

        morning(helper, couple.settlement(), 3, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "A later day rolls again");
        helper.succeed();
    }

    /** Each parent has no further child with anyone until the last one has grown up. */
    private static void pause(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        VillagerConversionGameTests.bed(helper, SECOND_FREE_BED);

        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "The couple has a growing child");

        // The mother moves out, another woman moves in beside the father.
        claim(helper, couple.settlement(), couple.mother(), VillagerConversionGameTests.bed(helper, new BlockPos(1, 1, 6)));
        Settler carla = TestChildren.settler(helper, couple.settlement(), "Carla", Gender.FEMALE, STAND);
        carla.setNoAi(true);
        claim(helper, couple.settlement(), carla, VillagerConversionGameTests.bed(helper, MOTHERS_BED));
        morning(helper, couple.settlement(), 3, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "The father's child still grows");

        for (int day = 4; day <= 7; day++) {
            morning(helper, couple.settlement(), day, MasteryRolls.never());
        }
        // The seventh morning after the birth: the child grows up and the father is free the same morning.
        morning(helper, couple.settlement(), 8, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "A new child once the last one has grown up");
        helper.succeed();
    }

    private static void limitAndSwitch(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        int max = CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.get();

        // Both settings are put back before the tick ends: no other test sees them.
        CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.set(2);
        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        CivModConfig.MAX_SETTLERS_PER_SETTLEMENT.set(max);
        assertChildren(helper, couple.settlement(), 0, "The settlement is full");

        CivModConfig.BIRTHS.set(false);
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        CivModConfig.BIRTHS.set(true);
        assertChildren(helper, couple.settlement(), 0, "Births switched off");

        morning(helper, couple.settlement(), 3, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "Room and switched on");
        helper.succeed();
    }

    // ---------------------------------------------------------------- childhood

    private static void growsUp(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler mother = TestChildren.settler(helper, settlement, "Berta", Gender.FEMALE, STAND);
        Settler father = TestChildren.settler(helper, settlement, "Adam", Gender.MALE, STAND);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, new BlockPos(5, 1, 7), mother.getUUID(),
                father.getUUID());
        SettlementData data = SettlementData.get(helper.getLevel());
        List<Component> chat = listen(helper);
        TestSettlements.foundedOn(settlement, today(helper) - 4);

        morning(helper, settlement, 0, MasteryRolls.never());
        helper.assertTrue(record(helper, child).daysLeft() == 7, "The day of the birth does not count");
        morning(helper, settlement, 1, MasteryRolls.never());
        morning(helper, settlement, 1, MasteryRolls.never());
        helper.assertTrue(record(helper, child).daysLeft() == 6, "A day counts once: " + record(helper, child));
        // Nobody looked on days 2 to 4: a morning counts only when it is looked at.
        morning(helper, settlement, 5, MasteryRolls.never());
        helper.assertTrue(record(helper, child).daysLeft() == 5, "One morning, not one per day passed: " + record(helper, child));

        data.removeMember(settlement, child.getUUID());
        morning(helper, settlement, 6, MasteryRolls.never());
        helper.assertTrue(record(helper, child).daysLeft() == 5, "A homeless child pauses: " + record(helper, child));
        child.joinSettlement(data, settlement);

        for (int day = 7; day <= 10; day++) {
            morning(helper, settlement, day, MasteryRolls.never());
        }
        helper.assertTrue(child.isChild() && record(helper, child).daysLeft() == 1, "Six mornings: " + record(helper, child));
        morning(helper, settlement, 11, MasteryRolls.never());

        helper.assertFalse(child.isChild(), "Grown up with the seventh morning");
        helper.assertTrue(record(helper, child).daysLeft() == 0 && record(helper, child).hasParent(mother.getUUID()),
                "Its parents are still known: " + record(helper, child));
        Component grown = Component.translatable("civmod.child.grown_up", child.getName());
        helper.assertTrue(chat.contains(grown), "Chat: " + chat);
        helper.assertTrue(diary(child).contains("grown_up"), "Its diary: " + diary(child));
        helper.assertTrue(diary(mother).contains("child_grown_up") && diary(father).contains("child_grown_up"),
                "The parents' diaries: " + diary(mother) + diary(father));
        helper.assertTrue(settlement.chronicle().equals(List.of(PeopleChronicleGameTests.line("grown_up", 5, "Kim"))),
                "The settlement chronicle: " + settlement.chronicle());

        // A normal settler: the same morning's automatic assignment takes it (and its jobless parents).
        helper.assertTrue(JobAssignments.check(data, helper.absolutePos(JOB_BLOCK), child.getUUID(), settlement.id())
                == JobAssignments.AssignResult.OK, "A job can be given now");
        helper.succeed();
    }

    private static void takesNoJob(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.MALE, STAND);
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = helper.absolutePos(JOB_BLOCK);

        JobAssignments.AssignResult checked = JobAssignments.check(SettlementData.get(level), jobBlock, child.getUUID(), settlement.id());
        helper.assertTrue(checked == JobAssignments.AssignResult.NO_JOBS, "The scroll: " + checked);
        JobAssignments.AssignResult assigned = SettlementWorld.assign(level, jobBlock, child, ModJobs.LUMBERJACK.get());
        helper.assertTrue(assigned == JobAssignments.AssignResult.NO_JOBS, "An assignment: " + assigned);
        AutoAssignment.setAuto(level, jobBlock, ModJobs.LUMBERJACK.get(), true);
        AutoAssignment.morning(level, settlement);
        helper.assertTrue(child.getJobs().isEmpty(), "The automatic assignment: " + child.getJobs());
        for (Participation part : Participation.values()) {
            boolean expected = part == Participation.NEEDS;
            helper.assertTrue(part.includes(child) == expected, part + " for the entity");
            helper.assertTrue(part.includes(SettlementData.get(level), child.getUUID()) == expected, part + " from the saved data");
        }
        helper.succeed();
    }

    /** Children and relatives never form a couple. */
    private static void relatives(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = parent(helper, settlement, "Adam", Gender.MALE, FATHERS_BED);
        BlockPos beside = VillagerConversionGameTests.bed(helper, MOTHERS_BED);

        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, STAND);
        assertNoCouple(helper, settlement, child, beside, "A child");

        UUID mother = UUID.randomUUID();
        Settler daughter = born(helper, settlement, "Dora", Gender.FEMALE, UUID.randomUUID(), adam.getUUID());
        assertNoCouple(helper, settlement, daughter, beside, "His daughter");

        adam.discard();
        SettlementData.get(helper.getLevel()).removeMember(settlement, adam.getUUID());
        Settler son = born(helper, settlement, "Erik", Gender.MALE, mother, adam.getUUID());
        claim(helper, settlement, son, helper.absolutePos(FATHERS_BED));
        Settler sister = born(helper, settlement, "Frida", Gender.FEMALE, mother, adam.getUUID());
        assertNoCouple(helper, settlement, sister, beside, "His sister");
        Settler halfSister = born(helper, settlement, "Greta", Gender.FEMALE, mother, UUID.randomUUID());
        assertNoCouple(helper, settlement, halfSister, beside, "His half sister");
        Settler mum = TestChildren.settler(helper, settlement, "Hanna", Gender.FEMALE, STAND);
        SettlementData.get(helper.getLevel()).births().add(son.getUUID(), mum.getUUID(), adam.getUUID(), 0, today(helper));
        assertNoCouple(helper, settlement, mum, beside, "His mother");

        Settler cousin = born(helper, settlement, "Ida", Gender.FEMALE, UUID.randomUUID(), UUID.randomUUID());
        claim(helper, settlement, cousin, beside);
        helper.assertTrue(settlement.couples().size() == 1, "Born here, not related: " + settlement.couples());
        helper.succeed();
    }

    /** A grown settler that was born here. */
    private static Settler born(GameTestHelper helper, Settlement settlement, String name, Gender gender, UUID mother, UUID father) {
        Settler settler = TestChildren.settler(helper, settlement, name, gender, STAND);
        settler.setNoAi(true);
        SettlementData.get(helper.getLevel()).births().add(settler.getUUID(), mother, father, 0, today(helper));
        return settler;
    }

    private static void assertNoCouple(GameTestHelper helper, Settlement settlement, Settler woman, BlockPos bed, String who) {
        woman.setNoAi(true);
        claim(helper, settlement, woman, bed);
        helper.assertTrue(settlement.couples().isEmpty(), who + ": " + settlement.couples());
    }

    private static void window(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.MALE, STAND);

        assertGrowingUp(helper, child, Component.translatable("civmod.gui.settler.grows_up", 7, child.getName()));
        for (int day = 1; day <= 6; day++) {
            morning(helper, settlement, day, MasteryRolls.never());
        }
        assertGrowingUp(helper, child, Component.translatable("civmod.gui.settler.grows_up.one", 1, child.getName()));
        morning(helper, settlement, 7, MasteryRolls.never());
        helper.assertTrue(SettlerInfo.of(child).person().growingUp().isEmpty(), "Grown up");
        helper.succeed();
    }

    private static void assertGrowingUp(GameTestHelper helper, Settler child, Component expected) {
        java.util.Optional<Component> line = SettlerInfo.of(child).person().growingUp();
        helper.assertTrue(line.equals(java.util.Optional.of(expected)), "The overview line: " + line);
    }

    private static void saveLoad(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.MALE, STAND);
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);

        Tag saved = SettlementData.CODEC.encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), data).getOrThrow();
        SettlementData loaded = SettlementData.CODEC
                .parse(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), saved).getOrThrow();
        helper.assertTrue(loaded.births().of(child.getUUID()).equals(data.births().of(child.getUUID())),
                "The birth record: " + loaded.births().of(child.getUUID()));

        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        child.saveWithoutId(output);
        Settler reloaded = com.gilfort.civmod.registry.ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        reloaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        helper.assertTrue(reloaded.isChild(), "A reloaded child is still a child");
        helper.succeed();
    }

    private static void deathAndRevival(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        morning(helper, couple.settlement(), 1, MasteryRolls.always());
        Settler child = children(helper, couple.settlement()).getFirst();
        ServerLevel level = helper.getLevel();

        child.kill(level);
        Corpse corpse = CorpseGameTests.onlyCorpse(helper, child.blockPosition());
        FallenSettler fallen = corpse.fallen().orElseThrow();
        helper.assertTrue(record(helper, child).dead(), "Recorded as dead");

        Settler revived = SettlerRevival.reviveCarried(level, fallen, corpse.position(), Component.literal("Tester"));
        corpse.discard();
        helper.assertTrue(revived.isChild() && !record(helper, revived).dead() && record(helper, revived).daysLeft() == 7,
                "Revived it is the same child: " + record(helper, revived));
        VillagerConversionGameTests.bed(helper, SECOND_FREE_BED);
        morning(helper, couple.settlement(), 2, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "Its parents wait for it again");

        revived.kill(level);
        CorpseGameTests.onlyCorpse(helper, revived.blockPosition()).discard();
        morning(helper, couple.settlement(), 3, MasteryRolls.always());
        assertChildren(helper, couple.settlement(), 1, "A dead child does not hold its parents back");
        helper.succeed();
    }

    /** The server's own 06:00: the clock moves a day on, in its own test environment. */
    private static void liveMorning(GameTestHelper helper) {
        Couple couple = couple(helper);
        VillagerConversionGameTests.bed(helper, FREE_BED);
        ServerLevel level = helper.getLevel();
        // The ticks before the clock moves let the server note the day of the batch.
        helper.runAfterDelay(2, () -> {
            ChildRules.use(new ChildRules(1.0, ChildRules.FALLBACK.childhoodDays(), ChildRules.FALLBACK.seatsPerTeacher(),
                    ChildRules.FALLBACK.teacherExp(), ChildRules.FALLBACK.schoolRoll(),
                    ChildRules.FALLBACK.schoolHours()));
            InnGameTests.setClock(level, today(helper) + 1, 0);
        });
        helper.runAfterDelay(5, () -> {
            ChildRules.use(ChildRules.FALLBACK);
            assertChildren(helper, couple.settlement(), 1, "06:00");
            helper.succeed();
        });
    }
}
