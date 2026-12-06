package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.CorpseWindow;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadRecord;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the record of the dead a settlement keeps (vault {@code Jobs/Undertaker.md}, spec #400, ticket #401): it is made
 * at a death, ends with the corpse, picks up corpses made before it existed and survives saving.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CorpseRecordGameTests {

    private static final BlockPos ZOMBIE_SPOT = new BlockPos(4, 1, 2);
    private static final String NAME = "Berta";
    private static final float DEADLY_HIT = 100.0F;
    private static final double SEARCH_RANGE = 10.0;
    private static final int ONE_CHECK_TICKS = Corpse.EXPIRY_CHECK_TICKS + 2;
    private static final String SAVE_KEY_OF_THE_DEAD = "dead";
    private static final String SAVE_KEY_OF_THE_CAUSE = "cause";

    private CorpseRecordGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "corpse_record_follows_a_death", CorpseRecordGameTests::followsADeath);
            TestFunctions.register(helper, "corpse_record_ends_with_a_revival", CorpseRecordGameTests::endsWithARevival);
            TestFunctions.register(helper, "corpse_record_ends_at_the_end_of_the_window", CorpseRecordGameTests::endsWithTheWindow);
            TestFunctions.register(helper, "corpse_record_ends_with_a_kill", CorpseRecordGameTests::endsWithAKill);
            TestFunctions.register(helper, "corpse_record_stays_while_unloaded", CorpseRecordGameTests::staysWhileUnloaded);
            TestFunctions.register(helper, "corpse_record_adds_an_old_corpse", CorpseRecordGameTests::addsAnOldCorpse);
            TestFunctions.register(helper, "corpse_record_is_saved", CorpseRecordGameTests::isSaved);
        });
    }

    /** A guard of a settlement that dies, and what to compare its record with. */
    private record Death(ServiceGameTests.Scene scene, UUID id, long deathDay, Corpse corpse) {

        ServerLevel level() {
            return (ServerLevel) corpse.level();
        }

        Settlement settlement() {
            return scene.settlement();
        }

        List<DeadEntry> entries() {
            return settlement().dead().entries();
        }

        void cleanUp(GameTestHelper helper) {
            level().getEntitiesOfClass(ItemEntity.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE)).forEach(ItemEntity::discard);
            level().getEntitiesOfClass(Zombie.class, new AABB(corpse.blockPosition()).inflate(SEARCH_RANGE)).forEach(Zombie::discard);
            corpse.discard();
            ServiceGameTests.cleanUp(level(), scene);
            helper.succeed();
        }
    }

    /** The guard of a settlement is struck dead by a zombie, the real death flow. */
    private static Death die(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler guard = scene.performer();
        CorpseGameTests.giveAPastAndGear(guard);
        UUID id = guard.getUUID();
        long deathDay = DayClock.day(level);
        BlockPos at = guard.blockPosition();
        Zombie zombie = helper.spawn(EntityTypes.ZOMBIE, ZOMBIE_SPOT);
        zombie.setNoAi(true);

        guard.hurtServer(level, level.damageSources().mobAttack(zombie), DEADLY_HIT);

        return new Death(scene, id, deathDay, CorpseGameTests.onlyCorpse(helper, at));
    }

    private static Component literal(String text) {
        return Component.literal(text);
    }

    /**
     * A member that dies is on the record at once, with its name, the place of the corpse, the state "corpse", the day of death
     * and the end of the window, what killed it and no claim.
     */
    private static void followsADeath(GameTestHelper helper) {
        Death death = die(helper);

        helper.assertTrue(death.entries().size() == 1, "One dead settler on the record: " + death.entries());
        DeadEntry entry = death.settlement().dead().find(death.id()).orElseThrow();
        helper.assertTrue(entry.name().getString().equals(NAME), "Its name: " + entry.name());
        helper.assertTrue(entry.pos().equals(death.corpse().blockPosition()), "Where the corpse lies: " + entry.pos());
        helper.assertTrue(entry.state() == DeadState.CORPSE, "A corpse: " + entry.state());
        helper.assertTrue(entry.deathDay() == death.deathDay(), "The day of death: " + entry.deathDay());
        helper.assertTrue(entry.endDay() == CorpseWindow.endDay(death.deathDay(), CorpseRules.get().windowDays()),
                "The end of the window: " + entry.endDay());
        helper.assertTrue(entry.cause().map(Component::getString).filter(text -> text.contains("Zombie")).isPresent(),
                "What killed it: " + entry.cause());
        helper.assertTrue(entry.claim().isEmpty(), "Nobody claimed it: " + entry.claim());
        death.cleanUp(helper);
    }

    /** A revival with a Totem takes the settler off the record. */
    private static void endsWithARevival(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        ServerPlayer player = TestPlayers.add(helper, death.corpse().position().add(1.0, 0.0, 1.0));
        player.setGameMode(GameType.SURVIVAL);
        helper.assertTrue(death.entries().size() == 1, "On the record before the revival");

        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        player.interactOn(death.corpse(), InteractionHand.MAIN_HAND, death.corpse().position());

        helper.assertTrue(death.corpse().isRemoved(), "The corpse is gone");
        helper.assertTrue(death.entries().isEmpty(), "Off the record: " + death.entries());
        level.getEntitiesOfClass(Settler.class, new AABB(death.corpse().blockPosition()).inflate(SEARCH_RANGE),
                settler -> settler.getUUID().equals(death.id())).forEach(Settler::discard);
        TestPlayers.remove(player);
        death.cleanUp(helper);
    }

    /** A corpse whose window is over ends, and its entry with it. */
    private static void endsWithTheWindow(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        long clockBefore = level.getOverworldClockTime();
        helper.assertTrue(death.entries().size() == 1, "On the record while the window runs");

        setClock(level, CorpseWindow.endDay(death.deathDay(), CorpseRules.get().windowDays()) * DayClock.DAY_TICKS);
        helper.startSequence().thenExecuteAfter(ONE_CHECK_TICKS, () -> {
            helper.assertTrue(death.corpse().isRemoved(), "The corpse ended with its window");
            helper.assertTrue(death.entries().isEmpty(), "Off the record: " + death.entries());
            setClock(level, clockBefore);
            death.cleanUp(helper);
        });
    }

    /** {@code /kill} on the corpse ends its entry. */
    private static void endsWithAKill(GameTestHelper helper) {
        Death death = die(helper);
        helper.assertTrue(death.entries().size() == 1, "On the record before the kill");

        death.corpse().kill(death.level());

        helper.assertTrue(death.corpse().isRemoved(), "The corpse is gone");
        helper.assertTrue(death.entries().isEmpty(), "Off the record: " + death.entries());
        death.cleanUp(helper);
    }

    /**
     * A corpse that leaves the world with its chunk is not gone: its entry stays, and the corpse that loads again does not add
     * a second one.
     */
    private static void staysWhileUnloaded(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        Corpse loaded = CorpseGameTests.reload(level, death.corpse());

        death.corpse().remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);

        helper.assertTrue(death.entries().size() == 1, "Still on the record while unloaded: " + death.entries());
        level.addFreshEntity(loaded);
        helper.assertTrue(death.entries().size() == 1, "Loaded again, still one entry: " + death.entries());
        loaded.discard();
        helper.assertTrue(death.entries().isEmpty(), "Off the record when the loaded corpse ends: " + death.entries());
        death.cleanUp(helper);
    }

    /**
     * A corpse saved before the record existed (no entry, no cause in its save) is added when it loads, once, however often it is
     * loaded again, and its cause reads as unknown.
     */
    private static void addsAnOldCorpse(GameTestHelper helper) {
        Death death = die(helper);
        ServerLevel level = death.level();
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        death.corpse().saveWithoutId(output);
        CompoundTag saved = output.buildResult();
        helper.assertTrue(saved.getCompound("fallen").orElseThrow().contains(SAVE_KEY_OF_THE_CAUSE), "The new save holds the cause");
        saved.getCompound("fallen").orElseThrow().remove(SAVE_KEY_OF_THE_CAUSE);
        death.corpse().remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        SettlementData.get(level).updateDead(death.settlement(), record -> record.without(death.id()));
        helper.assertTrue(death.entries().isEmpty(), "A world from before the record has no entry");

        Corpse old = ModEntityTypes.CORPSE.get().create(level, EntitySpawnReason.LOAD);
        old.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
        level.addFreshEntity(old);

        helper.assertTrue(death.entries().size() == 1, "The old corpse is on the record: " + death.entries());
        DeadEntry entry = death.entries().getFirst();
        helper.assertTrue(entry.settler().equals(death.id()) && entry.name().getString().equals(NAME), "Its settler: " + entry);
        helper.assertTrue(entry.pos().equals(old.blockPosition()) && entry.state() == DeadState.CORPSE, "Where it lies, as a corpse: " + entry);
        helper.assertTrue(entry.deathDay() == death.deathDay(), "The day of death: " + entry.deathDay());
        helper.assertTrue(entry.cause().isEmpty(), "Its cause is unknown: " + entry.cause());

        old.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        Corpse again = CorpseGameTests.reload(level, old);
        level.addFreshEntity(again);
        helper.assertTrue(death.entries().size() == 1, "Loaded again, still one entry: " + death.entries());
        again.discard();
        ServiceGameTests.cleanUp(level, death.scene());
        helper.succeed();
    }

    /**
     * The record is part of the settlement's save, with every field of an entry; a save without it loads with an empty record.
     */
    private static void isSaved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settlement settlement = scene.settlement();
        UUID claimant = UUID.randomUUID();
        List<DeadEntry> entries = new ArrayList<>();
        entries.add(new DeadEntry(UUID.randomUUID(), literal("Anna"), new BlockPos(3, 64, -7), DeadState.CORPSE, 4L, 12L,
                Optional.of(literal("Anna was slain by Zombie")), Optional.empty()));
        entries.add(new DeadEntry(UUID.randomUUID(), literal("Bert"), new BlockPos(-20, 70, 15), DeadState.CARRIED, 5L, 13L,
                Optional.empty(), Optional.of(claimant)));
        entries.add(new DeadEntry(UUID.randomUUID(), literal("Cora"), new BlockPos(8, 65, 9), DeadState.GRAVE, 6L, 14L,
                Optional.of(literal("Cora fell")), Optional.of(claimant)));
        SettlementData data = SettlementData.get(level);
        data.updateDead(settlement, record -> {
            DeadRecord changed = record;
            for (DeadEntry entry : entries) {
                changed = changed.with(entry);
            }
            return changed;
        });

        JsonElement written = Settlement.CODEC.encodeStart(JsonOps.INSTANCE, settlement).getOrThrow();
        Settlement loaded = Settlement.CODEC.parse(JsonOps.INSTANCE, written).getOrThrow();
        helper.assertTrue(loaded.dead().entries().equals(entries), "The record survives saving: " + loaded.dead().entries());
        helper.assertTrue(loaded.inn().equals(settlement.inn()) && loaded.origins().equals(settlement.origins()),
                "What shared the field with the record is unchanged");

        JsonObject withoutRecord = written.deepCopy().getAsJsonObject();
        helper.assertTrue(withoutRecord.has(SAVE_KEY_OF_THE_DEAD), "The record sits flat next to the other keys");
        withoutRecord.remove(SAVE_KEY_OF_THE_DEAD);
        Settlement old = Settlement.CODEC.parse(JsonOps.INSTANCE, withoutRecord).getOrThrow();
        helper.assertTrue(old.dead().entries().isEmpty(), "A save from before the record loads without dead: " + old.dead().entries());

        data.updateDead(settlement, record -> new DeadRecord(List.of()));
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    private static void setClock(ServerLevel level, long clock) {
        level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), clock);
    }
}
