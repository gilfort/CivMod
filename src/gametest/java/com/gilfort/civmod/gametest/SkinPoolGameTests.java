package com.gilfort.civmod.gametest;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSkins;
import com.gilfort.civmod.npc.SkinDraw;
import com.gilfort.civmod.npc.SkinEntry;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the skin pool (vault {@code Systems/Look.md}): the shipped entries, which skin a settler draws when it appears,
 * is born and grows up, and what is saved.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SkinPoolGameTests {

    private static final BlockPos STAND = new BlockPos(2, 1, 2);
    /** Enough draws that every skin of a handful comes up. */
    private static final int DRAWS = 200;

    private SkinPoolGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "skin_pool_shipped", SkinPoolGameTests::shipped);
            register(helper, "skin_pick_spawn", SkinPoolGameTests::spawnPick);
            register(helper, "skin_pick_filter", SkinPoolGameTests::filter);
            register(helper, "skin_pick_birth", SkinPoolGameTests::birth);
            register(helper, "skin_pick_inheritance", SkinPoolGameTests::inheritance);
            register(helper, "skin_grown_up_boy", SkinPoolGameTests::grownUpBoy);
            register(helper, "skin_grown_up_girl", SkinPoolGameTests::grownUpGirl);
            register(helper, "skin_save_load", SkinPoolGameTests::saveLoad);
            register(helper, "skin_missing_id", SkinPoolGameTests::missingId);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static Identifier skin(String name) {
        return CivMod.id(name);
    }

    private static SkinEntry entry(GameTestHelper helper, Identifier id) {
        Optional<SkinEntry> entry = SettlerSkins.entry(id);
        helper.assertTrue(entry.isPresent(), "A skin of the pool: " + id);
        return entry.orElseThrow();
    }

    private static Gender gender(Settler settler) {
        return settler.getPast().origin().orElseThrow().gender();
    }

    private static Settler reload(GameTestHelper helper, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        settler.saveWithoutId(output);
        Settler loaded = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
        return loaded;
    }

    // ---------------------------------------------------------------- the pool

    /** The ten skins of the mod: per type a neutral base, long hair and braid female, beard and elder male. */
    private static void shipped(GameTestHelper helper) {
        for (String type : List.of("plains", "taiga")) {
            assertEntry(helper, type, type, Optional.empty(), false, false);
            assertEntry(helper, type + "_long_hair", type, Optional.of(Gender.FEMALE), false, false);
            assertEntry(helper, type + "_braid", type, Optional.of(Gender.FEMALE), false, false);
            assertEntry(helper, type + "_beard", type, Optional.of(Gender.MALE), true, false);
            assertEntry(helper, type + "_elder", type, Optional.of(Gender.MALE), true, true);
        }
        helper.succeed();
    }

    private static void assertEntry(GameTestHelper helper, String name, String type, Optional<Gender> gender, boolean beard,
            boolean elder) {
        SkinEntry expected = new SkinEntry(skin(type), SkinEntry.SkinGender.of(gender), beard, elder, CivMod.id("human"));
        SkinEntry actual = entry(helper, skin(name));
        helper.assertTrue(actual.equals(expected), name + ": " + actual);
    }

    // ---------------------------------------------------------------- draws

    /** A settler from the egg wears a skin of its race that fits its gender, and the clients are told that one. */
    private static void spawnPick(GameTestHelper helper) {
        Set<Identifier> seen = new HashSet<>();
        for (int i = 0; i < 40; i++) {
            Settler settler = SettlerSpawnEggGameTests.spawn(helper, ModItems.SETTLER_SPAWN_EGG.get().getDefaultInstance(), STAND);
            SkinEntry entry = entry(helper, settler.getSkin());
            helper.assertTrue(entry.race().equals(settler.getRace()), "A skin of its race: " + entry);
            helper.assertTrue(entry.fits(Optional.of(gender(settler))), "A skin that fits a " + gender(settler) + ": " + settler.getSkin());
            helper.assertTrue(settler.shownSkin().equals(settler.getSkin()), "Synced: " + settler.shownSkin());
            seen.add(settler.getSkin());
            settler.discard();
        }
        helper.assertTrue(seen.size() > 2, "Not always the same skin: " + seen);
        helper.succeed();
    }

    /** The draw is over the race's skins of the settler's gender; a race without one takes any skin. */
    private static void filter(GameTestHelper helper) {
        RandomSource random = RandomSource.create(1L);
        Set<Identifier> women = new HashSet<>();
        Set<Identifier> unknown = new HashSet<>();
        Set<Identifier> nobody = new HashSet<>();
        for (int i = 0; i < DRAWS; i++) {
            women.add(SkinDraw.adult(CivMod.id("human"), Optional.of(Gender.FEMALE), random));
            unknown.add(SkinDraw.adult(CivMod.id("human"), Optional.empty(), random));
            nobody.add(SkinDraw.adult(CivMod.id("nobody"), Optional.of(Gender.FEMALE), random));
        }
        helper.assertTrue(women.equals(Set.of(skin("plains"), skin("plains_long_hair"), skin("plains_braid"), skin("taiga"),
                skin("taiga_long_hair"), skin("taiga_braid"))), "Female and neutral: " + women);
        helper.assertTrue(unknown.size() == 10, "No gender, the whole race pool: " + unknown);
        helper.assertTrue(nobody.size() == 10, "No skin of the race, any skin: " + nobody);
        helper.succeed();
    }

    /** A newborn takes the skin type of its parents, fits its gender and has no beard. */
    private static void birth(GameTestHelper helper) {
        ChildGameTests.Couple couple = ChildGameTests.couple(helper);
        couple.mother().setSkin(skin("taiga_braid"));
        couple.father().setSkin(skin("taiga_elder"));
        VillagerConversionGameTests.bed(helper, ChildGameTests.FREE_BED);

        Children.morning(helper.getLevel(), couple.settlement(), DayClock.day(helper.getLevel()) + 1, MasteryRolls.always());

        Settler child = couple.settlement().members().stream().map(helper.getLevel()::getEntity)
                .filter(entity -> entity instanceof Settler settler && settler.isChild()).map(Settler.class::cast).findFirst()
                .orElseThrow();
        SkinEntry entry = entry(helper, child.getSkin());
        helper.assertTrue(entry.type().equals(skin("taiga")), "The type of its parents: " + child.getSkin());
        helper.assertTrue(!entry.beard() && !entry.elder(), "No beard or grey hair: " + child.getSkin());
        helper.assertTrue(entry.fits(Optional.of(gender(child))), "Fits its gender: " + child.getSkin());
        helper.succeed();
    }

    /** With parents of two types a child takes either, never a beard or elder skin. */
    private static void inheritance(GameTestHelper helper) {
        RandomSource random = RandomSource.create(1L);
        List<Identifier> parents = List.of(skin("plains_long_hair"), skin("taiga_beard"));
        Set<Identifier> sons = new HashSet<>();
        Set<Identifier> orphans = new HashSet<>();
        for (int i = 0; i < DRAWS; i++) {
            sons.add(SkinDraw.child(CivMod.id("human"), Optional.of(Gender.MALE), parents, random));
            // No parent's skin is in the pool any more: any fitting skin.
            orphans.add(SkinDraw.child(CivMod.id("human"), Optional.of(Gender.MALE), List.of(skin("gone")), random));
        }
        helper.assertTrue(sons.equals(Set.of(skin("plains"), skin("taiga"))), "A son of both types: " + sons);
        helper.assertTrue(orphans.equals(sons), "Any fitting skin: " + orphans);
        helper.succeed();
    }

    /** A boy growing up draws from the male and neutral skins of his type without elder. */
    private static void grownUpBoy(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Set<Identifier> seen = new HashSet<>();
        long day = DayClock.day(helper.getLevel());
        RandomSource random = RandomSource.create(1L);
        for (int i = 0; i < 24; i++) {
            Settler boy = TestChildren.child(helper, settlement, "Bo" + i, Gender.MALE, STAND);
            boy.setNoAi(true);
            boy.setSkin(skin("taiga"));
            growUp(helper, settlement, boy, day, random);
            seen.add(boy.getSkin());
            boy.discard();
        }
        helper.assertTrue(seen.equals(Set.of(skin("taiga"), skin("taiga_beard"))), "Base or beard of his type: " + seen);
        Settler lost = TestChildren.child(helper, settlement, "Lou", Gender.MALE, STAND);
        lost.setNoAi(true);
        lost.setSkin(skin("gone"));
        growUp(helper, settlement, lost, day, random);
        helper.assertTrue(lost.getSkin().equals(skin("gone")), "A type nobody knows: " + lost.getSkin());
        helper.succeed();
    }

    /** A girl keeps her skin when she grows up. */
    private static void grownUpGirl(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler girl = TestChildren.child(helper, settlement, "Gina", Gender.FEMALE, STAND);
        girl.setNoAi(true);
        girl.setSkin(skin("plains_braid"));
        growUp(helper, settlement, girl, DayClock.day(helper.getLevel()), RandomSource.create(1L));
        helper.assertTrue(girl.getSkin().equals(skin("plains_braid")), "Kept: " + girl.getSkin());
        helper.succeed();
    }

    private static void growUp(GameTestHelper helper, Settlement settlement, Settler child, long day, RandomSource random) {
        for (int later = 1; later <= 30 && child.isChild(); later++) {
            Children.morning(helper.getLevel(), settlement, day + later, random);
        }
        helper.assertTrue(!child.isChild(), "Grown up");
    }

    // ---------------------------------------------------------------- saving

    private static void saveLoad(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler settler = TestChildren.settler(helper, settlement, "Sam", Gender.MALE, STAND);
        settler.setSkin(skin("taiga_beard"));

        Settler loaded = reload(helper, settler);

        helper.assertTrue(loaded.getSkin().equals(skin("taiga_beard")), "Saved: " + loaded.getSkin());
        helper.assertTrue(loaded.shownSkin().equals(skin("taiga_beard")), "Synced: " + loaded.shownSkin());
        helper.succeed();
    }

    /** A skin whose pack is gone stays saved; the base skin shows. */
    private static void missingId(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler settler = TestChildren.settler(helper, settlement, "Mia", Gender.FEMALE, STAND);
        Identifier gone = Identifier.fromNamespaceAndPath("somepack", "red_hair");
        settler.setSkin(gone);

        Settler loaded = reload(helper, settler);

        helper.assertTrue(settler.getSkin().equals(gone) && loaded.getSkin().equals(gone), "Kept: " + loaded.getSkin());
        helper.assertTrue(settler.shownSkin().equals(skin("plains")) && loaded.shownSkin().equals(skin("plains")),
                "The base skin shows: " + loaded.shownSkin());
        helper.succeed();
    }
}
