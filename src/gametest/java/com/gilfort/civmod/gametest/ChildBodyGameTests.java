package com.gilfort.civmod.gametest;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the body of a child (vault {@code Systems/Children.md}): its hitbox. What the client draws is on the
 * playtest checklist.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ChildBodyGameTests {

    private static final BlockPos STAND = new BlockPos(2, 1, 7);
    private static final double TOLERANCE = 1.0E-4;
    private static final Box ADULT = new Box(0.6, 1.8, 1.62);
    private static final Box ADULT_SITTING = new Box(0.6, 1.3, 1.04);
    /** The child model is 18 px tall, the adult one 32 px. */
    private static final Box CHILD = new Box(0.3375, 1.0125, 0.91125);
    private static final Box CHILD_SITTING = new Box(0.3375, 0.73125, 0.585);

    private ChildBodyGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> register(helper, "child_hitbox", ChildBodyGameTests::hitbox));
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** The size of a settler. */
    private record Box(double width, double height, double eyeHeight) {
    }

    private static void assertBox(GameTestHelper helper, Settler settler, Box box, String when) {
        helper.assertTrue(Math.abs(settler.getBbWidth() - box.width()) < TOLERANCE
                        && Math.abs(settler.getBbHeight() - box.height()) < TOLERANCE
                        && Math.abs(settler.getEyeHeight() - box.eyeHeight()) < TOLERANCE
                        && Math.abs(settler.getBoundingBox().getYsize() - box.height()) < TOLERANCE,
                when + ": " + settler.getBbWidth() + " x " + settler.getBbHeight() + ", eyes at " + settler.getEyeHeight());
    }

    private static void sit(Settler settler) {
        Vec3 seat = settler.position();
        settler.sitDown(seat, 0.0F);
    }

    private static void hitbox(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adult = TestChildren.settler(helper, settlement, "Adam", Gender.MALE, STAND);
        assertBox(helper, adult, ADULT, "An adult");

        Settler child = TestChildren.child(helper, settlement, "Kim", Gender.FEMALE, new BlockPos(5, 1, 7));
        helper.assertTrue(child.isChild(), "The synched flag");
        assertBox(helper, child, CHILD, "A child");
        sit(child);
        assertBox(helper, child, CHILD_SITTING, "A sitting child");
        child.standUp();
        assertBox(helper, child, CHILD, "A child that stood up again");

        assertBox(helper, reload(helper, child), CHILD, "A loaded child");

        for (int day = 1; day <= ChildRules.get().childhoodDays(); day++) {
            Children.morning(helper.getLevel(), settlement, DayClock.day(helper.getLevel()) + day, MasteryRolls.never());
        }
        helper.assertTrue(!child.isChild(), "Grown up after its childhood");
        assertBox(helper, child, ADULT, "A grown child");
        sit(child);
        assertBox(helper, child, ADULT_SITTING, "A grown child sitting");
        helper.succeed();
    }

    /** A second entity read from what the settler saves. */
    private static Settler reload(GameTestHelper helper, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        settler.saveWithoutId(output);
        Settler loaded = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
        return loaded;
    }
}
