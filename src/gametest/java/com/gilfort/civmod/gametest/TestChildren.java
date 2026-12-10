package com.gilfort.civmod.gametest;

import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.Place;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * The shared child of the GameTests: a settler of a settlement that is a child without having been born, so a test needs no
 * couple, no free bed and no roll.
 */
final class TestChildren {

    private TestChildren() {
    }

    /**
     * @param helper     the test
     * @param settlement the settlement the child lives in
     * @param name       the child's name
     * @param gender     son or daughter
     * @param at         where it stands, relative to the test
     * @return a child with its whole childhood ahead, born today to parents that do not exist
     */
    static Settler child(GameTestHelper helper, Settlement settlement, String name, Gender gender, BlockPos at) {
        return child(helper, settlement, name, gender, at, UUID.randomUUID(), UUID.randomUUID());
    }

    /**
     * Like {@link #child(GameTestHelper, Settlement, String, Gender, BlockPos)}, born to the given parents.
     *
     * @param helper     the test
     * @param settlement the settlement the child lives in
     * @param name       the child's name
     * @param gender     son or daughter
     * @param at         where it stands, relative to the test
     * @param mother     the mother's UUID
     * @param father     the father's UUID
     * @return the child
     */
    static Settler child(GameTestHelper helper, Settlement settlement, String name, Gender gender, BlockPos at, UUID mother, UUID father) {
        Settler child = settler(helper, settlement, name, gender, at);
        Children.makeChild(helper.getLevel(), child, mother, father, DayClock.day(helper.getLevel()));
        return child;
    }

    /**
     * An adult of the settlement with a gender, so it can pair.
     *
     * @param helper     the test
     * @param settlement its settlement
     * @param name       its name
     * @param gender     its gender
     * @param at         where it stands, relative to the test
     * @return the settler
     */
    static Settler settler(GameTestHelper helper, Settlement settlement, String name, Gender gender, BlockPos at) {
        Settler settler = AutoAssignmentGameTests.settler(helper, settlement, name, at);
        settler.getPast().setOrigin(new SettlerOrigin(gender, Optional.empty(), Place.somewhere(CivMod.id("plains")), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty()));
        return settler;
    }
}
