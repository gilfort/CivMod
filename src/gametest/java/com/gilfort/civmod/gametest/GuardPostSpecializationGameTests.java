package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.item.JobPicker;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.menu.StationTypesTab;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.AutoAssignment;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Specializations of the Guard Post (spec #425, ticket #427): a shield unlocks the Knight, a bow the Archer,
 * and a settler holds one Guard Job at most.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardPostSpecializationGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;

    private GuardPostSpecializationGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_post_unlocks_knight_and_archer", GuardPostSpecializationGameTests::unlocks);
            register(helper, "guard_post_one_guard_job", GuardPostSpecializationGameTests::oneGuardJob);
            register(helper, "guard_post_specialization_lost", GuardPostSpecializationGameTests::lost);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A Guard Post and a settler working it as a Guard. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper) {
        return ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
    }

    private static List<Job> offered(GameTestHelper helper, BlockPos post) {
        return JobPlaces.lines(StationTypeGameTests.block(helper.getLevel(), post)).stream().map(JobPlaces.Line::job).toList();
    }

    private static List<Job> jobs(Settler settler) {
        return settler.getJobs().stream().map(SettlerJob::jobType).toList();
    }

    /** The window of the settler as a survival player next to it opens it. */
    private static SettlerMenu window(Player player, Settler settler) {
        player.snapTo(settler.getX(), settler.getY(), settler.getZ());
        return new SettlerMenu(1, player.getInventory(), settler, SettlerInfo.of(settler));
    }

    /**
     * The Guard Post has the Station Types tab: a shield in its first slot unlocks the Knight, a bow in the second the
     * Archer, and each item is used up. Both are taken through the job switcher and through automatic assignment.
     */
    private static void unlocks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = scene(helper);
        BlockPos post = helper.absolutePos(POST);
        Job guard = ModJobs.GUARD.get();
        Job knight = CivModJobs.KNIGHT.get();
        Job archer = CivModJobs.ARCHER.get();
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);

        helper.assertTrue(StationTypeGameTests.menu(helper, player, post).tab(StationTypesTab.class).filter(StationTypesTab::shown).isPresent(),
                "The Guard Post has the Station Types tab");
        helper.assertValueEqual(offered(helper, post), List.of(guard), "Without Station Types only the Guard");
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD), "The slot takes the shield and it is used up");
        helper.assertValueEqual(offered(helper, post), List.of(guard, knight), "A shield unlocks the Knight");
        StationTypeGameTests.setLevel(helper, POST, 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 1, Items.BOW), "The slot takes the bow and it is used up");
        helper.assertValueEqual(offered(helper, post), List.of(guard, knight, archer), "A bow unlocks the Archer");

        for (Job job : List.of(knight, archer)) {
            helper.assertTrue(job.category() == JobCategory.GUARD && job.parent().filter(guard::equals).isPresent(),
                    "A Specialization of the Guard: " + job.id());
            helper.assertFalse(job.description().getString().startsWith("job."), "It has a description: " + job.id());
        }
        helper.assertValueEqual(knight.indefiniteName().getString(), "a Knight", "The Knight's name");
        helper.assertValueEqual(archer.indefiniteName().getString(), "an Archer", "The Archer's name");

        Settler first = scene.performer();
        SettlerMenu window = window(player, first);
        helper.assertValueEqual(window.getInfo().jobStates().getFirst().switchTo(), List.of(knight, archer), "The job switcher offers both");
        helper.assertTrue(window.switchJob(player, 0, knight), "The Guard becomes a Knight");
        helper.assertValueEqual(jobs(first), List.of(knight), "Its job list");

        Settler second = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 1, 3))),
                "Second", true);
        helper.assertTrue(AutoAssignment.setAuto(level, post, archer, true), "Automatic assignment of the Archer is switched on");
        helper.assertValueEqual(jobs(second), List.of(archer), "The jobless settler becomes an Archer");

        // Back to level 1: a bigger block left in the settlement data would push later tests' blocks out.
        StationTypeGameTests.setLevel(helper, POST, 1);
        ServiceGameTests.cleanUp(level, scene, second);
        helper.succeed();
    }

    /**
     * A Guard takes no second Job of the Guard category at another Guard Post, neither in the job picker nor by replacing its
     * holder, and the player reads why. At its own post it switches between Guard, Knight and Archer.
     */
    private static void oneGuardJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = scene(helper);
        BlockPos post = helper.absolutePos(POST);
        BlockPos otherRelative = new BlockPos(8, 1, 1);
        TestSettlements.setBlock(helper, otherRelative, ModBlocks.GUARD_POST.get());
        BlockPos other = helper.absolutePos(otherRelative);
        Job guard = ModJobs.GUARD.get();
        Job knight = CivModJobs.KNIGHT.get();
        Job archer = CivModJobs.ARCHER.get();
        helper.assertTrue(StationTypeGameTests.unlock(helper, other, 0, Items.SHIELD), "The other post offers the Knight");
        Settler settler = scene.performer();
        List<Component> overlay = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, settler.position(), message -> { }, overlay::add);
        ItemStack scroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
        scroll.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.jobBlock(other, "Guard"));
        player.setItemInHand(InteractionHand.MAIN_HAND, scroll);

        JobPicker.choose(player, new JobPicker.Choose(other, settler.getId(), knight));
        helper.assertValueEqual(keys(overlay), List.of("civmod.scroll.assign.guard_job"), "The player reads why");
        helper.assertValueEqual(jobs(settler), List.of(guard), "The Guard stays what it is");

        Settler holder = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(7, 1, 3))),
                "Holder", true);
        helper.assertTrue(SettlementWorld.assign(level, other, holder, knight) == JobAssignments.AssignResult.OK, "A Knight at the other post");
        overlay.clear();
        JobPicker.replace(player, new JobPicker.Replace(other, settler.getId(), knight, holder.getUUID()));
        helper.assertValueEqual(keys(overlay), List.of("civmod.scroll.assign.guard_job"), "No second Guard job by replacing either");
        helper.assertValueEqual(jobs(holder), List.of(knight), "The holder keeps its Job");

        StationTypeGameTests.setLevel(helper, POST, 2);
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD) && StationTypeGameTests.unlock(helper, post, 1, Items.BOW),
                "Both unlocked at its own post");
        Player mock = helper.makeMockPlayer(GameType.SURVIVAL);
        for (Job next : List.of(knight, archer, guard)) {
            helper.assertTrue(window(mock, settler).switchJob(mock, 0, next), "Switches to " + next.id());
            helper.assertValueEqual(jobs(settler), List.of(next), "Its job list");
        }
        // The switcher, asked for a settler with a Guard job elsewhere, offers none here.
        helper.assertValueEqual(JobAssignments.switchOptions(SettlementData.get(level), post, settler.getUUID(), List.of(knight)),
                List.of(), "No second Guard job through the switcher");

        TestPlayers.remove(player);
        StationTypeGameTests.setLevel(helper, POST, 1);
        ServiceGameTests.cleanUp(level, scene, holder);
        helper.succeed();
    }

    /**
     * A Knight whose shield is replaced in the Station Types slot is a Guard again, an Archer likewise; when the post breaks it
     * has no job and is a Laborer. What it carries stays with it.
     */
    private static void lost(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = scene(helper);
        BlockPos post = helper.absolutePos(POST);
        Job guard = ModJobs.GUARD.get();
        Settler settler = scene.performer();
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);

        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD), "Knight unlocked");
        helper.assertTrue(window(player, settler).switchJob(player, 0, CivModJobs.KNIGHT.get()), "It is a Knight");
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.BOW), "The bow replaces the shield in the slot");
        helper.assertValueEqual(jobs(settler), List.of(guard), "The Knight is a Guard again");
        helper.assertTrue(window(player, settler).switchJob(player, 0, CivModJobs.ARCHER.get()), "It is an Archer");
        helper.assertTrue(StationTypeGameTests.unlock(helper, post, 0, Items.SHIELD), "The shield replaces the bow");
        helper.assertValueEqual(jobs(settler), List.of(guard), "The Archer is a Guard again");

        helper.assertTrue(window(player, settler).switchJob(player, 0, CivModJobs.KNIGHT.get()), "A Knight once more");
        level.destroyBlock(post, false);
        helper.assertValueEqual(jobs(settler), List.of(), "Without its post it is a Laborer");
        helper.assertTrue(settler.getInventory().getItem(Settler.OFFHAND).is(Items.SHIELD), "It keeps what it carries");
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    private static List<String> keys(List<Component> messages) {
        return messages.stream().map(message -> message.getContents() instanceof TranslatableContents contents ? contents.getKey() : "").toList();
    }
}
