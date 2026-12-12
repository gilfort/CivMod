package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.item.XpItems;
import com.gilfort.civmod.job.GuardKills;
import com.gilfort.civmod.job.KillXpRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the XP of a kill (vault {@code Systems/Settler XP.md}, "Kill XP"): the vanilla value of the mob unless a pack
 * sets one, paid to the Guard, Knight or Archer whose hit or arrow lands the killing blow, through the one XP entry point
 * (Mending weapons first, then the counter, then XP items). The kills are real: a Guard's fight and an Archer's shot, or a
 * deadly damage source for the cases a fight does not reach. The tests that change the rules put the shipped ones back.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class KillXpGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    private static final BlockPos IN_SIGHT = new BlockPos(8, 1, 2);
    private static final BlockPos AT_THE_GUARD = new BlockPos(4, 1, 2);
    private static final float DEADLY_HIT = 1000.0F;
    private static final int CREEPER_POINTS = 5;
    private static final int NUGGET_POINTS = 20;
    private static final int PLAIN_ARROWS = 16;

    private KillXpGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "kill_xp_vanilla_values", KillXpGameTests::vanillaValues);
            register(helper, "kill_xp_pack_sets_value", KillXpGameTests::packSetsValue);
            register(helper, "kill_xp_guard_hit", KillXpGameTests::guardHit);
            register(helper, "kill_xp_archer_arrow", KillXpGameTests::archerArrow);
            register(helper, "kill_xp_mends_weapon_not_armor", KillXpGameTests::mendsWeaponNotArmor);
            register(helper, "kill_xp_becomes_items", KillXpGameTests::becomesItems);
            register(helper, "kill_xp_other_sources_give_nothing", KillXpGameTests::otherSources);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static Settler plainSettler(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        BlockPos pos = helper.absolutePos(new BlockPos(2, 1, 2));
        settler.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        return settler;
    }

    /** A creeper that stands still next to the Guard, with the Guard's own fight switched off so only the test hits. */
    private static Creeper creeperAtGuard(GameTestHelper helper, Settler guard) {
        guard.setNoAi(true);
        return GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, AT_THE_GUARD);
    }

    private static void killedBy(GameTestHelper helper, Mob mob, net.minecraft.world.damagesource.DamageSource source) {
        mob.hurtServer(helper.getLevel(), source, DEADLY_HIT);
    }

    // ---------------------------------------------------------------- the value

    /** Without a pack the value is vanilla's: 5 for most, 10 for a blaze, 12 for a baby zombie. */
    private static void vanillaValues(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler killer = plainSettler(helper);
        BlockPos at = new BlockPos(5, 1, 5);
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, at), 5, "zombie");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.SKELETON, at), 5, "skeleton");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, at), 5, "creeper");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.SPIDER, at), 5, "spider");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.WITCH, at), 5, "witch");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.ENDERMAN, at), 5, "enderman");
        check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.BLAZE, at), 10, "blaze");
        Zombie baby = GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, at);
        baby.setBaby(true);
        check(helper, killer, baby, 12, "baby zombie");
        helper.assertTrue(level.getEntitiesOfClass(Mob.class, helper.getBounds()).isEmpty(), "The mobs of the test are gone");
        killer.discard();
        helper.succeed();
    }

    private static void check(GameTestHelper helper, Settler killer, Mob mob, int expected, String name) {
        // The pumpkin that the spawn helper puts on a zombie's head is armor, and armor adds 1 to 3 points, as in vanilla.
        mob.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        int points = GuardKills.killXp(helper.getLevel(), mob, killer);
        mob.discard();
        helper.assertTrue(points == expected, "A " + name + " is worth " + expected + ": " + points);
    }

    /** A pack sets the value per mob type, later files win, the other mobs keep the vanilla value. */
    private static void packSetsValue(GameTestHelper helper) {
        Settler killer = plainSettler(helper);
        BlockPos at = new BlockPos(5, 1, 5);
        try {
            helper.assertTrue(KillXpRules.merge(List.of()).equals(KillXpRules.FALLBACK), "No file: every mob keeps its value");
            KillXpRules.use(KillXpRules.merge(List.of(
                    JsonParser.parseString("{\"xp\": {\"minecraft:zombie\": 8, \"minecraft:creeper\": 3}}"),
                    JsonParser.parseString("{\"xp\": {\"minecraft:creeper\": 0, \"minecraft:witch\": 40}}"),
                    JsonParser.parseString("{}"))));
            check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, at), 8, "zombie of the pack");
            check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, at), 0, "creeper of the later file");
            check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.WITCH, at), 40, "witch of the later file");
            check(helper, killer, GuardCombatGameTests.spawn(helper, EntityTypes.SKELETON, at), 5, "skeleton the pack leaves alone");
            boolean rejected = false;
            try {
                KillXpRules.merge(List.of(JsonParser.parseString("{\"xp\": {\"minecraft:zombie\": -1}}")));
            } catch (RuntimeException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "A negative value is refused");
        } finally {
            KillXpRules.use(KillXpRules.FALLBACK);
            killer.discard();
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- who is paid

    /** A Guard that kills a creeper in a real fight collects its 5 points. */
    private static void guardHit(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, new ItemStack(Items.STONE_SWORD));
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        Creeper creeper = GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, IN_SIGHT);
        helper.onEachTick(() -> {
            if (!creeper.isAlive()) {
                helper.assertTrue(guard.getXp().points() == CREEPER_POINTS, "The kill gives 5 points: " + guard.getXp().points());
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    /** An Archer whose arrow lands the killing blow collects the points. */
    private static void archerArrow(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ArcherGameTests.armed(helper, new ItemStack(Items.BOW), new ItemStack(Items.ARROW, PLAIN_ARROWS));
        ServerLevel level = helper.getLevel();
        Settler archer = scene.performer();
        Creeper creeper = GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, new BlockPos(11, 1, 2));
        helper.onEachTick(() -> {
            if (!creeper.isAlive()) {
                helper.assertTrue(archer.getXp().points() == CREEPER_POINTS, "The arrow's kill gives 5 points: " + archer.getXp().points());
                ServiceGameTests.cleanUp(level, scene);
                helper.succeed();
            }
        });
    }

    /** A kill by something else, or by a settler without a Guard job, pays nobody. */
    private static void otherSources(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, new ItemStack(Items.STONE_SWORD));
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        Settler civilian = plainSettler(helper);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().fall());
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().genericKill());
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().playerAttack(player));
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(GuardCombatGameTests.spawn(helper, EntityTypes.ZOMBIE, IN_SIGHT)));
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(civilian));
        helper.assertTrue(guard.getXp().points() == 0, "No guard did a killing blow: " + guard.getXp().points());
        helper.assertTrue(civilian.getXp().points() == 0, "A settler without a Guard job gets nothing: " + civilian.getXp().points());
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(guard));
        helper.assertTrue(guard.getXp().points() == CREEPER_POINTS, "Its own blow pays: " + guard.getXp().points());
        level.getEntitiesOfClass(Mob.class, helper.getBounds()).forEach(Mob::discard);
        civilian.discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    // ---------------------------------------------------------------- where it goes

    /** The points repair a Mending weapon on the belt first, 2 durability each; worn armor is not mended. */
    private static void mendsWeaponNotArmor(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, new ItemStack(Items.STONE_SWORD));
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        var mending = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING);
        ItemStack sword = new ItemStack(Items.IRON_SWORD);
        sword.setDamageValue(14);
        sword.enchant(mending, 1);
        guard.getInventory().setItem(Settler.BELT_START, sword);
        ItemStack chest = new ItemStack(Items.IRON_CHESTPLATE);
        chest.setDamageValue(30);
        chest.enchant(mending, 1);
        guard.setItemSlot(EquipmentSlot.CHEST, chest);

        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(guard));
        helper.assertTrue(sword.getDamageValue() == 4, "5 points repair 10 durability of the weapon: " + sword.getDamageValue());
        helper.assertTrue(guard.getXp().points() == 0, "All of it went into the weapon: " + guard.getXp().points());
        killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(guard));
        helper.assertTrue(sword.getDamageValue() == 0 && guard.getXp().points() == CREEPER_POINTS - 2,
                "The weapon takes 4 points, 1 is left: " + sword.getDamageValue() + ", " + guard.getXp().points());
        helper.assertTrue(guard.getItemBySlot(EquipmentSlot.CHEST).getDamageValue() == 30, "The armor is not mended: " + guard.getItemBySlot(EquipmentSlot.CHEST).getDamageValue());
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /** A whole item's worth of kill XP becomes an XP item in the buffer of the Guard's job; the rest stays in the counter. */
    private static void becomesItems(GameTestHelper helper) {
        ServiceGameTests.Scene scene = GuardCombatGameTests.scene(helper, new ItemStack(Items.STONE_SWORD));
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        int kills = NUGGET_POINTS / CREEPER_POINTS + 1;
        for (int i = 0; i < kills; i++) {
            killedBy(helper, creeperAtGuard(helper, guard), level.damageSources().mobAttack(guard));
        }
        int items = guard.getWork().buffer(helper.absolutePos(POST)).count(ModItems.EXPERIENCE_NUGGET.get());
        helper.assertTrue(ModItems.EXPERIENCE_NUGGET.get().equals(XpItems.handIn().item()), "The shipped rules hand in the Experience Nugget");
        helper.assertTrue(items == 1 && guard.getXp().points() == CREEPER_POINTS, "One item, 5 left: " + items + ", " + guard.getXp().points());
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }
}
