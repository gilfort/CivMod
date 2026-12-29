package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementChronicle;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Brings a dead settler back (vault {@code Jobs/Undertaker.md}) from its {@link Corpse} for a player, or from the arms of an
 * Undertaker: the settler stands where the corpse lay or where the Undertaker puts it, with the health and gear it was saved
 * with, and is given back what it held, as far as that is still free.
 * <p>
 * The membership comes back even into a full settlement; without its settlement the settler is homeless. Its jobs come back
 * one by one in their priority order, each with its "Auto" switch and library limit, where the JobBlock is still there, connected
 * and has a free place. The bed comes back if it still stands in the settlement and nobody has it. A guard point pick and a mission
 * offer assignment do not come back. Nothing simulates the time it was dead, and nothing protects it afterwards.
 */
public final class SettlerRevival {

    /** The items that revive a corpse; a data pack tunes it, by default only the Totem of Undying. */
    static final TagKey<Item> REVIVAL_ITEMS = TagKey.create(Registries.ITEM, CivMod.id("revival_items"));

    private static final int TOTEM_PARTICLES = 30;
    private static final double TOTEM_PARTICLE_SPREAD_BLOCKS = 0.3;
    private static final double TOTEM_PARTICLE_SPEED = 0.2;

    private SettlerRevival() {
    }

    /**
     * @param stack an item stack
     * @return whether it revives a corpse
     */
    public static boolean isRevivalItem(ItemStack stack) {
        return stack.is(REVIVAL_ITEMS);
    }

    /**
     * Revives the settler of a corpse and uses up one revival item as for any player: a creative player keeps it.
     *
     * @param level  the level
     * @param corpse the corpse; it is removed
     * @param fallen whom the corpse is of
     * @param player the player who revives it
     * @param held   the stack with the revival item
     */
    static void revive(ServerLevel level, Corpse corpse, FallenSettler fallen, Player player, ItemStack held) {
        held.consume(1, player);
        bringBack(level, fallen, corpse.position(), player.getName());
        corpse.discard();
    }

    /**
     * Revives the settler an Undertaker carries, or the one a Gravestone held. The revival item is not used up here: the Undertaker
     * takes it from its Mortuary, or keeps it, and a player pays it at the grave. The settler leaves the record of the dead of its
     * settlement.
     *
     * @param level   the level
     * @param fallen  the dead settler; the settler of a grave has no gear
     * @param at      where it stands up
     * @param reviver who brings it back, named in the settler's diary and in the chat line
     * @return the revived settler
     */
    public static Settler reviveCarried(ServerLevel level, FallenSettler fallen, Vec3 at, Component reviver) {
        DeadRecords.forget(level, fallen);
        return bringBack(level, fallen, at, reviver);
    }

    /** The settler stands up at a place, joins its settlement again and tells who brought it back. */
    private static Settler bringBack(ServerLevel level, FallenSettler fallen, Vec3 at, Component reviver) {
        Settler settler = standUp(level, fallen, at);
        SettlementData.get(level).births().revived(settler.getUUID());
        Optional<Settlement> settlement = fallen.settlement(level);
        // The saved settler still has the home of the old settlement; without it, it gets the homeless one.
        settlement.ifPresentOrElse(home -> takeBack(level, settler, home, fallen), settler::becomeHomeless);
        Diary.nearDeath(settler, reviver.getString());
        celebrate(level, settler);
        SettlerDeath.tell(level, settler, settlement, Component.translatable("civmod.settler.revived", settler.getName(), reviver));
        return settler;
    }

    /** The settler as it was saved, at a place. */
    private static Settler standUp(ServerLevel level, FallenSettler fallen, Vec3 at) {
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        if (settler == null) {
            throw new IllegalStateException("The settler type made no settler for the dead " + fallen.settlerId() + " at " + at);
        }
        fallen.read(level, settler.problemPath(), input -> {
            settler.load(input);
            return settler;
        });
        settler.snapTo(at, settler.getYRot(), 0.0F);
        level.addFreshEntity(settler);
        return settler;
    }

    private static void takeBack(ServerLevel level, Settler settler, Settlement settlement, FallenSettler fallen) {
        SettlementData data = SettlementData.get(level);
        settler.joinSettlement(data, settlement);
        SettlementChronicle.writeNamed(settler, ModSettlementEntryTypes.REVIVAL.get());
        fallen.jobs().forEach(old -> takeBackJob(level, settler, old));
        fallen.bed().ifPresent(bed -> SettlerBeds.reclaim(level, data, settlement, settler.getUUID(), bed));
    }

    private static void takeBackJob(ServerLevel level, Settler settler, FallenSettler.OldJob old) {
        SettlerJob job = old.job();
        JobAssignments.AssignResult result = job.apprentice() ? SettlementWorld.apprentice(level, job.jobBlock(), settler, job.jobType())
                : SettlementWorld.assign(level, job.jobBlock(), settler, job.jobType());
        if (result != JobAssignments.AssignResult.OK) {
            return;
        }
        settler.setJobAuto(job.jobBlock(), job.auto());
        old.libraryLimit().ifPresent(limit -> Patterns.enforceLimit(level, job.jobBlock(), job.jobType(), settler.getUUID(), limit));
    }

    private static void celebrate(ServerLevel level, Settler settler) {
        Vec3 at = settler.position();
        level.playSound(null, settler.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.NEUTRAL, 1.0F, 1.0F);
        level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, at.x, at.y + settler.getBbHeight() / 2.0, at.z, TOTEM_PARTICLES,
                TOTEM_PARTICLE_SPREAD_BLOCKS, settler.getBbHeight() / 2.0, TOTEM_PARTICLE_SPREAD_BLOCKS, TOTEM_PARTICLE_SPEED);
    }
}
