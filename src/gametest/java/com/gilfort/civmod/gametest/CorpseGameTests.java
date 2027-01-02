package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.job.NeedState;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.resources.Identifier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the corpse a dead settlement member leaves (vault {@code Jobs/Undertaker.md}, spec #393, ticket #395): who
 * leaves one, where it lies, what it keeps, that nothing harms or moves it and that it survives a reload.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CorpseGameTests {

    private static final BlockPos ZOMBIE_SPOT = new BlockPos(4, 1, 2);
    static final BlockPos CLERK = new BlockPos(8, 1, 1);
    static final BlockPos CRAFT = new BlockPos(11, 1, 1);
    static final BlockPos BED = new BlockPos(4, 1, 4);
    private static final BlockPos SPOT = new BlockPos(2, 1, 4);
    private static final BlockPos LYING = new BlockPos(8, 1, 5);
    /** The middle of the pool, at the height of the floor. */
    private static final BlockPos POOL = new BlockPos(8, 0, 5);
    private static final BlockPos MID_AIR = new BlockPos(12, 5, 6);
    /** Far above the floor: no ground within 8 blocks. */
    private static final BlockPos HIGH_UP = new BlockPos(6, 30, 4);
    /** Not the default skin, so a lost skin shows. */
    private static final Identifier SKIN = CivMod.id("taiga_beard");
    private static final int XP = 42;
    static final int LIBRARY_LIMIT = 3;
    /** Long enough that no effect or fire ends during a test. */
    private static final int EFFECT_TICKS = 600;
    private static final int FOOD_LEVEL = 7;
    /** How far around a death a test looks for the corpse and for dropped items. */
    private static final double SEARCH_RANGE = 10.0;

    /** Far more damage than a settler has health. */
    private static final float DEADLY_HIT = 100.0F;

    private CorpseGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "corpse_of_a_member", CorpseGameTests::member);
            TestFunctions.register(helper, "corpse_remembers_its_settler", CorpseGameTests::remembers);
            TestFunctions.register(helper, "corpse_of_another_race_shows_no_clothes", CorpseGameTests::otherRaceShowsNoClothes);
            TestFunctions.register(helper, "corpse_saves_a_living_settler", CorpseGameTests::savesALivingSettler);
            TestFunctions.register(helper, "corpse_only_of_a_member", CorpseGameTests::onlyOfAMember);
            TestFunctions.register(helper, "corpse_lies_on_a_safe_spot", CorpseGameTests::safeSpot);
            TestFunctions.register(helper, "corpse_cannot_be_harmed_or_moved", CorpseGameTests::fixed);
        });
    }

    /**
     * A member that a mob kills leaves a corpse at once, nothing drops, and the players near it read where the corpse lies.
     */
    private static void member(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler guard = scene.performer();
        List<Component> heard = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, guard.position(), heard::add);
        BlockPos at = guard.blockPosition();

        guard.hurtServer(level, level.damageSources().mobAttack(zombie(helper)), DEADLY_HIT);

        helper.assertTrue(guard.isRemoved(), "The corpse takes the place of the death animation");
        Corpse corpse = onlyCorpse(helper, at);
        helper.assertTrue(corpse.blockPosition().equals(at), "It lies where the settler stood: " + corpse.blockPosition() + " / " + at);
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(SEARCH_RANGE)).isEmpty(), "Nothing dropped");
        helper.assertTrue(heard.stream().anyMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals("civmod.settler.died.corpse")
                && List.of(contents.getArgs()).subList(1, 4).equals(List.of(at.getX(), at.getY(), at.getZ()))), "Death line with the place: " + heard);

        corpse.discard();
        level.getEntitiesOfClass(Zombie.class, new AABB(at).inflate(SEARCH_RANGE)).forEach(Zombie::discard);
        TestPlayers.remove(player);
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /**
     * The corpse keeps the settler as it was, its settlement, its jobs with priority order, "Auto" switch and library limit,
     * its bed, the day of death and its gear, while the death releases the claims. A save and reload changes none of it.
     */
    private static void remembers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = scene.performer();
        SettlementData data = SettlementData.get(level);
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        BlockPos clerk = workplace(helper, CLERK, ModBlocks.CLERK_BLOCK.get(), settler, ModJobs.DELIVERYMAN.get());
        BlockPos craft = workplace(helper, CRAFT, ModBlocks.CRAFTSPERSON_BLOCK.get(), settler, ModJobs.CRAFTSPERSON.get());
        settler.setJobAuto(clerk, false);
        // A priority order the player chose, not the order of assignment.
        SettlementWorld.setJobs(level, settler, List.of(settler.jobAt(craft).orElseThrow(), settler.jobAt(post).orElseThrow(),
                settler.jobAt(clerk).orElseThrow()));
        List<SettlerJob> jobs = settler.getJobs();
        Patterns.enforceLimit(level, craft, ModJobs.CRAFTSPERSON.get(), settler.getUUID(), LIBRARY_LIMIT);
        BlockPos bed = helper.absolutePos(BED);
        data.assignBed(scene.settlement(), bed, settler.getUUID());
        giveAPastAndGear(settler);
        List<DiaryEntry> diary = settler.getPast().chronicle().entries();
        List<ItemStack> gear = settler.getInventory().getItems().stream().map(ItemStack::copy).toList();
        UUID id = settler.getUUID();

        settler.kill(level);

        Corpse corpse = onlyCorpse(helper, settler.blockPosition());
        FallenSettler fallen = corpse.fallen().orElseThrow();
        helper.assertTrue(fallen.settlementId() == scene.settlement().id(), "Its settlement: " + fallen.settlementId());
        helper.assertTrue(fallen.jobs().stream().map(FallenSettler.OldJob::job).toList().equals(jobs),
                "Its jobs in order with the Auto switch: " + fallen.jobs());
        helper.assertTrue(fallen.jobs().stream().map(FallenSettler.OldJob::libraryLimit).toList()
                .equals(List.of(Optional.of(LIBRARY_LIMIT), Optional.empty(), Optional.empty())), "Its library limit: " + fallen.jobs());
        helper.assertTrue(fallen.bed().equals(Optional.of(bed)), "Its bed: " + fallen.bed());
        helper.assertTrue(fallen.deathDay() == DayClock.day(level), "The day of death: " + fallen.deathDay());

        Settler saved = load(level, fallen.savedSettler());
        helper.assertTrue(saved.getUUID().equals(id), "The same settler: " + saved);
        assertPast(helper, saved, diary);
        helper.assertTrue(saved.getJobs().isEmpty() && saved.getSettlementId() < 0, "The saved settler holds no claim itself");
        helper.assertTrue(same(saved.getInventory().getItems(), gear), "Its gear: " + saved.getInventory().getItems());
        helper.assertTrue(same(fallen.gear(level), gear), "The gear of the corpse: " + fallen.gear(level));

        for (BlockPos jobBlock : List.of(post, clerk, craft)) {
            helper.assertFalse(JobAssignments.holds(data, jobBlock, id), "Released: " + jobBlock);
        }
        helper.assertTrue(JobBlockSite.blockAt(level, craft).orElseThrow().workerLimit(ModJobs.CRAFTSPERSON.get(), id).isEmpty(),
                "The library forgot it");
        helper.assertTrue(scene.settlement().bedOf(id).isEmpty() && !scene.settlement().members().contains(id), "Bed and membership are free");

        helper.assertTrue(corpse.skin().equals(SKIN) && corpse.worn(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                && corpse.worn(EquipmentSlot.HEAD).isEmpty(), "The body shows skin and armor");

        assertSameAfterReload(helper, corpse);

        corpse.discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /** A race that wears its clothes unseen shows none on its corpse either; the corpse keeps them as gear. */
    private static void otherRaceShowsNoClothes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = scene.performer();
        settler.setRace(CivMod.id("other_race_for_tests"));
        settler.getInventory().setItem(Settler.ARMOR_START + 1, new ItemStack(Items.IRON_CHESTPLATE));

        settler.kill(level);

        Corpse corpse = onlyCorpse(helper, settler.blockPosition());
        helper.assertTrue(corpse.worn(EquipmentSlot.CHEST).isEmpty(), "The body shows no armor");
        helper.assertTrue(corpse.fallen().orElseThrow().gear(level).stream().anyMatch(stack -> stack.is(Items.IRON_CHESTPLATE)),
                "The corpse keeps the chestplate");
        corpse.discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    static void giveAPastAndGear(Settler settler) {
        settler.setCustomName(Component.literal("Berta"));
        settler.setSkin(SKIN);
        settler.getXp().restore(XP);
        settler.getSkills().set(ModJobs.GUARD.get(), new SettlerSkills.Skill(7, 3));
        CivModApi.addDiaryEntry(settler, ModDiaryEntryTypes.HOMELESS, List.of());
        SimpleContainer inventory = settler.getInventory();
        inventory.setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        inventory.setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        inventory.setItem(Settler.ARMOR_START + 1, new ItemStack(Items.IRON_CHESTPLATE));
    }

    /** Name, looks, race, XP, skill and diary as {@link #giveAPastAndGear} set them. */
    static void assertPast(GameTestHelper helper, Settler settler, List<DiaryEntry> diary) {
        helper.assertTrue(settler.getName().getString().equals("Berta"), "Name: " + settler.getName());
        helper.assertTrue(settler.getSkin().equals(SKIN) && settler.getRace().equals(Races.HUMAN), "Looks and race");
        helper.assertTrue(settler.getXp().points() == XP, "XP: " + settler.getXp().points());
        helper.assertTrue(settler.getSkills().get(ModJobs.GUARD.get()).equals(new SettlerSkills.Skill(7, 3)), "Skills");
        helper.assertTrue(settler.getPast().chronicle().entries().equals(diary), "Diary: " + settler.getPast().chronicle().entries());
    }

    private static void assertSameAfterReload(GameTestHelper helper, Corpse corpse) {
        ServerLevel level = helper.getLevel();
        Corpse loaded = reload(level, corpse);
        FallenSettler before = corpse.fallen().orElseThrow();
        FallenSettler after = loaded.fallen().orElseThrow();
        helper.assertTrue(after.savedSettler().equals(before.savedSettler()) && after.settlementId() == before.settlementId()
                && after.jobs().equals(before.jobs()) && after.bed().equals(before.bed()) && after.deathDay() == before.deathDay(),
                "Reloaded, it remembers the same: " + after);
        helper.assertTrue(loaded.skin().equals(SKIN) && loaded.worn(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "and looks the same");
        helper.assertTrue(loaded.position().equals(corpse.position()) && loaded.getBoundingBox().equals(corpse.getBoundingBox())
                && loaded.getDirection() == corpse.getDirection(), "and lies the same: " + loaded.getBoundingBox());
        helper.assertTrue(same(after.gear(level), before.gear(level)), "and keeps the gear");
        loaded.discard();
    }

    /**
     * The saved settler is the one a revival loads: alive with 1 health and without the effects, fire, cold, lack of air or
     * missed time it died with, but with its food, needs and gear.
     */
    private static void savesALivingSettler(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(LYING)),
                "Faller", true);
        double speed = settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double maxHealth = settler.getAttributeValue(Attributes.MAX_HEALTH);
        settler.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, EFFECT_TICKS));
        settler.addEffect(new MobEffectInstance(MobEffects.HEALTH_BOOST, EFFECT_TICKS));
        settler.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, EFFECT_TICKS));
        settler.igniteForTicks(EFFECT_TICKS);
        settler.setAirSupply(0);
        settler.setTicksFrozen(EFFECT_TICKS);
        // A fall and a knock that were not over: they must not hurt or throw the revived settler.
        settler.fallDistance = 10.0;
        settler.setDeltaMovement(1.0, 0.0, 0.0);
        settler.getFood().setLevel(FOOD_LEVEL);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        // Missed time that was still waiting when it died.
        settler.getWork().setCatchUp(100L, 4000L);
        NeedState needs = settler.getWork().needState();
        List<ItemStack> gear = settler.getInventory().getItems().stream().map(ItemStack::copy).toList();

        settler.hurtServer(level, level.damageSources().genericKill(), DEADLY_HIT);

        CompoundTag savedSettler = onlyCorpse(helper, helper.absolutePos(LYING)).fallen().orElseThrow().savedSettler();
        Settler saved = load(level, savedSettler);
        helper.assertTrue(saved.isAlive() && saved.getHealth() == 1.0F, "Alive with 1 health: " + saved.getHealth());
        helper.assertTrue(saved.deathTime == 0 && saved.hurtTime == 0 && saved.getInvulnerableTime() == 0,
                "No trace of the blow: " + saved.deathTime + " / " + saved.hurtTime + " / " + saved.getInvulnerableTime());
        helper.assertTrue(saved.getActiveEffects().isEmpty() && saved.getAbsorptionAmount() == 0.0F,
                "No effects: " + saved.getActiveEffects() + " / " + saved.getAbsorptionAmount());
        helper.assertTrue(saved.getAttributeValue(Attributes.MOVEMENT_SPEED) == speed
                        && saved.getAttributeValue(Attributes.MAX_HEALTH) == maxHealth,
                "Nothing of the effects stays: " + saved.getAttributeValue(Attributes.MOVEMENT_SPEED) + " / "
                        + saved.getAttributeValue(Attributes.MAX_HEALTH));
        helper.assertTrue(saved.getRemainingFireTicks() <= 0 && saved.getTicksFrozen() == 0
                        && saved.getAirSupply() == saved.getMaxAirSupply(),
                "Not burning, frozen or out of breath: " + saved.getRemainingFireTicks() + " / " + saved.getTicksFrozen() + " / "
                        + saved.getAirSupply());
        helper.assertTrue(saved.fallDistance == 0.0 && saved.getDeltaMovement().equals(Vec3.ZERO),
                "Neither falling nor thrown: " + saved.fallDistance + " / " + saved.getDeltaMovement());
        helper.assertTrue(saved.getFood().level() == FOOD_LEVEL, "Its food: " + saved.getFood().level());
        helper.assertTrue(saved.getWork().needState().equals(needs), "Its needs: " + saved.getWork().needState());
        helper.assertTrue(same(saved.getInventory().getItems(), gear), "Its gear: " + saved.getInventory().getItems());
        WorkSave.BuffersSnapshot work = WorkSave.BuffersSnapshot.CODEC
                .parse(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), savedSettler.get("buffers"))
                .getOrThrow();
        helper.assertTrue(work.catchUp().equals(WorkSave.CatchUpState.NONE), "No time to catch up: " + work.catchUp());

        onlyCorpse(helper, helper.absolutePos(LYING)).discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /** The saved settler of a corpse, loaded but not put into the level. */
    static Settler load(ServerLevel level, CompoundTag savedSettler) {
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        settler.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), savedSettler));
        return settler;
    }

    /**
     * A homeless settler, a visitor of the inn, a death in the void and a mission death leave no corpse and behave as
     * before: the first three die with the death animation, and all but the mission death drop what the settler carried.
     */
    private static void onlyOfAMember(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        BlockPos at = scene.performer().blockPosition();
        AABB area = new AABB(at).inflate(SEARCH_RANGE);
        List<Component> heard = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, scene.performer().position(), heard::add);
        Vec3 spot = Vec3.atBottomCenterOf(helper.absolutePos(SPOT));
        Settler homeless = ServiceGameTests.settler(helper, scene.settlement(), spot, "Homeless", false);
        Settler visitor = ServiceGameTests.settler(helper, scene.settlement(), spot, "Visitor", false);
        visitor.becomeVisitor(scene.settlement().id());

        for (Settler settler : List.of(homeless, visitor)) {
            settler.kill(level);
            assertDiedAsBefore(helper, settler, area);
        }
        Settler fallen = scene.performer();
        fallen.hurtServer(level, level.damageSources().fellOutOfWorld(), DEADLY_HIT);
        assertDiedAsBefore(helper, fallen, area);
        helper.assertFalse(scene.settlement().members().contains(fallen.getUUID()), "The void death frees the membership");
        helper.assertTrue(heard.stream().filter(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals("civmod.settler.died")).count() == 2, "No place for the homeless and the void death: " + heard);

        Settler adventurer = ServiceGameTests.settler(helper, scene.settlement(), spot, "Adventurer", true);
        adventurer.perish(level);
        helper.assertTrue(level.getEntitiesOfClass(Corpse.class, area).isEmpty(), "No corpse of a mission death");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "A mission death loses everything");

        TestPlayers.remove(player);
        ServiceGameTests.cleanUp(level, scene, homeless, visitor);
        helper.succeed();
    }

    private static void assertDiedAsBefore(GameTestHelper helper, Settler settler, AABB area) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(settler.isDeadOrDying() && !settler.isRemoved(), "It dies with the animation: " + settler.getName());
        helper.assertTrue(level.getEntitiesOfClass(Corpse.class, area).isEmpty(), "No corpse of " + settler.getName());
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, area);
        helper.assertTrue(drops.stream().anyMatch(drop -> drop.getItem().is(Items.COOKED_BEEF)), "Its pockets drop");
        drops.forEach(ItemEntity::discard);
    }

    /**
     * The corpse lies on the nearest solid ground without fluid within 8 blocks of the death, found at the death; without
     * such a spot it stays where the settler died.
     */
    private static void safeSpot(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        // A pool of 3 x 3 in the floor, filled with water and then with lava.
        for (Block fluid : List.of(Blocks.WATER, Blocks.LAVA)) {
            // Emptied first: lava poured next to water turns to stone.
            BlockPos.betweenClosed(POOL.offset(-1, 0, -1), POOL.offset(1, 0, 1)).forEach(pos -> {
                helper.setBlock(pos.below(), Blocks.STONE);
                helper.setBlock(pos, Blocks.AIR);
            });
            BlockPos.betweenClosed(POOL.offset(-1, 0, -1), POOL.offset(1, 0, 1)).forEach(pos -> helper.setBlock(pos, fluid));
            Corpse corpse = corpseOfADeathAt(helper, scene, Vec3.atBottomCenterOf(helper.absolutePos(POOL)));
            BlockPos lies = helper.relativePos(corpse.blockPosition());
            helper.assertTrue(lies.getY() == 1 && lies.distManhattan(POOL.above()) == 2, "On the nearest edge of the " + fluid + ": " + lies);
            helper.assertTrue(level.getFluidState(corpse.blockPosition()).isEmpty()
                    && level.getFluidState(corpse.blockPosition().below()).isEmpty(), "Dry: " + lies);
            corpse.discard();
        }

        Corpse fromTheAir = corpseOfADeathAt(helper, scene, Vec3.atBottomCenterOf(helper.absolutePos(MID_AIR)));
        helper.assertTrue(fromTheAir.position().equals(Vec3.atBottomCenterOf(helper.absolutePos(MID_AIR.atY(1)))),
                "A death mid-air lies on the ground below: " + helper.relativePos(fromTheAir.blockPosition()));
        fromTheAir.discard();

        helper.setBlock(MID_AIR.atY(1), Blocks.STONE_SLAB);
        Corpse onTheSlab = corpseOfADeathAt(helper, scene, Vec3.atBottomCenterOf(helper.absolutePos(MID_AIR.atY(1))).add(0.0, 0.5, 0.0));
        helper.assertTrue(onTheSlab.position().equals(Vec3.atBottomCenterOf(helper.absolutePos(MID_AIR.atY(1))).add(0.0, 0.5, 0.0)),
                "On top of a slab, not inside it: " + onTheSlab.position());
        onTheSlab.discard();

        Vec3 high = Vec3.atBottomCenterOf(helper.absolutePos(HIGH_UP)).add(0.3, 0.2, -0.3);
        Corpse adrift = corpseOfADeathAt(helper, scene, high);
        helper.assertTrue(adrift.position().equals(high), "Without a safe spot in 8 blocks it stays at the death point: " + adrift.position());
        adrift.discard();

        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /** The corpse of a member that dies at a spot. */
    private static Corpse corpseOfADeathAt(GameTestHelper helper, ServiceGameTests.Scene scene, Vec3 at) {
        Settler settler = ServiceGameTests.settler(helper, scene.settlement(), at, "Faller", true);
        settler.kill(helper.getLevel());
        return onlyCorpse(helper, BlockPos.containing(at));
    }

    /**
     * A player can aim along the whole lying body but not hurt it; damage, explosions, pushes, pistons, water and a missing
     * floor change nothing; {@code /kill} removes it and drops the gear.
     */
    private static void fixed(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler settler = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(LYING)),
                "Faller", true);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        settler.getInventory().setItem(Settler.ARMOR_START + 1, new ItemStack(Items.IRON_CHESTPLATE));
        // Facing south: the head points to positive z.
        settler.kill(level);
        Corpse corpse = onlyCorpse(helper, helper.absolutePos(LYING));
        Vec3 spot = corpse.position();
        assertAimedAtButNotAttacked(helper, corpse);

        ServerPlayer player = TestPlayers.add(helper, spot.add(2.0, 0.0, 0.0));
        DamageSources damage = level.damageSources();
        for (DamageSource source : List.of(damage.mobAttack(zombie(helper)), damage.playerAttack(player), damage.lava(),
                damage.fellOutOfWorld(), damage.genericKill())) {
            helper.assertFalse(corpse.hurtServer(level, source, DEADLY_HIT), "Refused: " + source.getMsgId());
        }
        level.explode(null, spot.x + 1.0, spot.y, spot.z, 3.0F, Level.ExplosionInteraction.NONE);
        corpse.push(1.0, 1.0, 1.0);
        corpse.move(MoverType.SELF, new Vec3(1.0, 0.0, 0.0));
        BlockPos piston = LYING.west();
        helper.setBlock(piston, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
        helper.setBlock(piston.west(), Blocks.REDSTONE_BLOCK);

        helper.startSequence().thenExecuteAfter(10, () -> {
            helper.assertTrue(helper.getBlockState(piston).getValue(PistonBaseBlock.EXTENDED), "The piston went out");
            helper.assertTrue(corpse.position().equals(spot), "The piston moved nothing: " + corpse.position());
            helper.setBlock(piston.west(), Blocks.AIR);
            helper.setBlock(piston, Blocks.AIR);
            helper.setBlock(LYING, Blocks.AIR);
            helper.setBlock(LYING.north(), Blocks.WATER);
            BlockPos.betweenClosed(LYING.below().offset(-1, 0, -1), LYING.below().offset(1, 0, 1))
                    .forEach(pos -> helper.setBlock(pos, Blocks.AIR));
        }).thenExecuteAfter(30, () -> {
            helper.assertFalse(level.getFluidState(corpse.blockPosition()).isEmpty(), "The water reached it");
            helper.assertTrue(!corpse.isRemoved() && corpse.position().equals(spot),
                    "Neither water nor gravity moved it: " + corpse.position() + " / " + spot);

            assertKillDropsGear(helper, corpse);
            TestPlayers.remove(player);
            level.getEntitiesOfClass(Zombie.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE)).forEach(Zombie::discard);
            ServiceGameTests.cleanUp(level, scene);
        }).thenSucceed();
    }

    /** The corpse faces south, so its hitbox is long along z. */
    private static void assertAimedAtButNotAttacked(GameTestHelper helper, Corpse corpse) {
        AABB box = corpse.getBoundingBox();
        helper.assertTrue(corpse.getDirection() == Direction.SOUTH && near(box.getZsize(), Corpse.LENGTH) && near(box.getZsize(), 34.0 * 0.9375 / 16.0)
                && near(box.getXsize(), Corpse.WIDTH), "The hitbox lies along the body: " + box);
        for (double along : new double[] {-0.85, 0.0, 0.85}) {
            Vec3 eye = corpse.position().add(0.0, 2.0, along);
            helper.assertTrue(box.clip(eye, eye.add(0.0, -3.0, 0.0)).isPresent(), "A player can aim at it, " + along + " from the middle");
        }
        helper.assertTrue(corpse.isPickable() && !corpse.isAttackable() && !corpse.canBeHitByProjectile(), "Aimed at, not attacked");
    }

    private static void assertKillDropsGear(GameTestHelper helper, Corpse corpse) {
        ServerLevel level = helper.getLevel();
        corpse.kill(level);
        helper.assertTrue(corpse.isRemoved(), "/kill removes it");
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE));
        for (Item item : List.of(Items.IRON_SWORD, Items.IRON_CHESTPLATE, Items.COOKED_BEEF)) {
            helper.assertTrue(drops.stream().anyMatch(drop -> drop.getItem().is(item)), "The gear drops: " + item);
        }
        drops.forEach(ItemEntity::discard);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-4;
    }

    /** A JobBlock in the scene's settlement and the settler at work there. */
    static BlockPos workplace(GameTestHelper helper, BlockPos relative, Block block, Settler settler, Job job) {
        TestSettlements.setBlock(helper, relative, block);
        BlockPos pos = helper.absolutePos(relative);
        helper.assertTrue(SettlementWorld.assign(helper.getLevel(), pos, settler, job) == JobAssignments.AssignResult.OK,
                "Assigned: " + job);
        return pos;
    }

    static Corpse onlyCorpse(GameTestHelper helper, BlockPos near) {
        List<Corpse> corpses = helper.getLevel().getEntitiesOfClass(Corpse.class, new AABB(near).inflate(SEARCH_RANGE));
        helper.assertTrue(corpses.size() == 1, "One corpse: " + corpses);
        return corpses.getFirst();
    }

    /** What the chunk save and load do to the corpse; the copy is not put into the level. */
    static Corpse reload(ServerLevel level, Corpse corpse) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        corpse.saveWithoutId(output);
        Corpse loaded = ModEntityTypes.CORPSE.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        return loaded;
    }

    static boolean same(List<ItemStack> stacks, List<ItemStack> expected) {
        return stacks.size() == expected.size()
                && IntStream.range(0, stacks.size()).allMatch(slot -> ItemStack.matches(stacks.get(slot), expected.get(slot)));
    }

    private static Zombie zombie(GameTestHelper helper) {
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, ZOMBIE_SPOT);
        zombie.setNoAi(true);
        return zombie;
    }
}
