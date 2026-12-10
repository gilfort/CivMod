package com.gilfort.civmod.gametest;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.Visit;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the one answer to whether a settler takes part in a part of settlement life ({@link Participation}): by the
 * settler itself and by the saved data alone.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ParticipationGameTests {

    private ParticipationGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "participation_member_takes_part_visitor_does_not", ParticipationGameTests::memberAndVisitor);
            register(helper, "participation_visitor_on_record_takes_no_job", ParticipationGameTests::visitorOnRecord);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** A member takes part in everything and can be dismissed once homeless; a visitor takes part in nothing and cannot. */
    private static void memberAndVisitor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        Settler member = scene.performer();
        for (Participation part : Participation.values()) {
            helper.assertTrue(part.includes(member), "A member takes part: " + part);
        }
        helper.assertFalse(Participation.canBeDismissed(member), "A member is not dismissed");

        Settler homeless = ServiceGameTests.settler(helper, scene.settlement(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 1, 3))),
                "Homeless", false);
        helper.assertTrue(Participation.canBeDismissed(homeless), "A homeless settler can be dismissed");

        homeless.becomeVisitor(scene.settlement().id());
        for (Participation part : Participation.values()) {
            helper.assertFalse(part.includes(homeless), "A visitor takes no part: " + part);
        }
        helper.assertFalse(Participation.canBeDismissed(homeless), "A visitor is not dismissed");

        homeless.discard();
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /** Job assignment knows a settler by UUID only: the visit on record keeps the visitor out, also with the settlement's id. */
    private static void visitorOnRecord(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        SettlementData data = SettlementData.get(level);
        BlockPos jobBlock = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        UUID visitor = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        helper.assertTrue(JobAssignments.check(data, jobBlock, visitor, scene.settlement().id()) == JobAssignments.AssignResult.OK,
                "Without a visit on record it may join");

        data.updateInn(scene.settlement(), inn -> inn.withVisit(new Visit(visitor, jobBlock, Optional.empty(), Long.MAX_VALUE)));

        JobAssignments.AssignResult result = JobAssignments.check(data, jobBlock, visitor, scene.settlement().id());
        helper.assertTrue(result == JobAssignments.AssignResult.NO_JOBS, "A visitor takes no Job: " + result);
        for (Participation part : Participation.values()) {
            helper.assertFalse(part.includes(data, visitor), "A visitor takes no part: " + part);
            helper.assertTrue(part.includes(data, other), "Anyone else takes part: " + part);
        }
        data.updateInn(scene.settlement(), inn -> inn.withoutVisit(visitor));
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }
}
