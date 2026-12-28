package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.inn.Hiring;
import com.gilfort.civmod.item.DeliverySlipItem;
import com.gilfort.civmod.job.BookOffer;
import com.gilfort.civmod.job.PlayerTalk;
import com.gilfort.civmod.ownership.SettlerAccess;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SlipOrders;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;

/**
 * What a player's right-click with the main hand does to a settler: a healing item heals it ({@link HandHealing}), a Delivery
 * Slip goes into the post of a Clerk, a Book of Knowledge is written or read, food in the hand feeds it, a piece of clothing in the hand puts it on, Shift with an
 * empty hand talks to it ({@link PlayerTalk}), anything else opens its window. A visitor of an inn ignores food, is hired
 * with the price stack ({@link Hiring}) and is asked to stay longer in its window.
 * <p>
 * A stranger of the settler's settlement (spec #490) may heal, feed and talk to it and open its window. Handing over a slip, hiring
 * a visitor and dressing change the settlement, so the server refuses them with an action bar message ({@link SettlerAccess}).
 */
final class SettlerInteraction {

    private SettlerInteraction() {
    }

    /**
     * @param settler the settler that was clicked
     * @param player  the player
     * @param held    the stack in the player's main hand
     */
    static void onRightClick(Settler settler, ServerPlayer player, ItemStack held) {
        if (HandHealing.tryHeal(settler, player, held) || handOverSlip(settler, player, held) || handOverBook(settler, player, held)) {
            return;
        }
        if (settler.isVisitor()) {
            // The price in the hand hires the visitor; it eats at the Pantry and nowhere else, so food does nothing.
            if (!held.isEmpty() && Hiring.hire(player, settler, held) != Hiring.Outcome.WRONG_ITEM) {
                return;
            }
        } else if (SettlerFood.isEdible(held)) {
            feed(settler, player, held);
            return;
        }
        // There is no clothing in a child's size: the click opens its window.
        if (!settler.isChild() && dress(settler, player, held)) {
            return;
        }
        // A settler that does not talk (asleep) opens its window like on a plain right-click.
        if (!(player.isShiftKeyDown() && held.isEmpty() && PlayerTalk.talk(settler, player).isPresent())) {
            settler.openWindow(player, Optional.empty());
        }
    }

    /**
     * A Delivery Slip in the hand of a player who clicks a Clerk is meant for its post (vault {@code Jobs/Clerk.md}), shift or
     * not; a slip that cannot go in gets a message. False for any other item or settler.
     */
    private static boolean handOverSlip(Settler settler, ServerPlayer player, ItemStack held) {
        if (!held.is(ModItems.DELIVERY_SLIP.get())) {
            return false;
        }
        Optional<JobBlockSite> post = settler.jobBlockOf(ModJobs.CLERK.get()).flatMap(jobBlock -> JobBlockSite.at(player.level(), jobBlock));
        if (post.isEmpty()) {
            return false;
        }
        if (!SettlerAccess.mayChangeOrTell(player.level(), settler, player)) {
            return true;
        }
        // A creative player keeps the slip, so the post gets a second one.
        ItemStack handed = player.hasInfiniteMaterials() ? DeliverySlipItem.duplicate(held) : held;
        switch (SlipOrders.handIn(player.level(), post.get(), handed)) {
            case TAKEN -> {
                held.consume(1, player);
                // The page turn of a Ledger; it is the whole confirmation.
                player.level().playSound(null, settler.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0F, 1.0F);
            }
            case NOT_FILLED -> refuseSlip(player, "civmod.slip.hand_over.not_filled");
            case NO_FREE_SLOT -> refuseSlip(player, "civmod.slip.hand_over.no_free_slot");
        }
        return true;
    }

    /** A Book of Knowledge goes into the settler's pockets to be written or read (vault {@code Systems/Job Improvements.md}). */
    private static boolean handOverBook(Settler settler, ServerPlayer player, ItemStack held) {
        if (!held.is(ModItems.BOOK_OF_KNOWLEDGE.get())) {
            return false;
        }
        if (!SettlerAccess.mayChangeOrTell(player.level(), settler, player)) {
            return true;
        }
        BookOffer offer = settler.getWork().offerBook(held);
        if (offer == BookOffer.TAKEN) {
            held.consume(1, player);
            player.level().playSound(null, settler.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.BLOCKS, 1.0F, 1.0F);
        } else {
            player.sendOverlayMessage(Component.translatable(offer.reason(), settler.getName()).withStyle(ChatFormatting.RED));
        }
        return true;
    }

    private static void refuseSlip(ServerPlayer player, String reason) {
        player.sendOverlayMessage(Component.translatable(reason).withStyle(ChatFormatting.RED));
    }

    /** A piece of clothing in the hand goes into its slot and the piece worn there goes back to the player. */
    private static boolean dress(Settler settler, ServerPlayer player, ItemStack held) {
        if (!settler.getClothing().accepts(held)) {
            return false;
        }
        if (!SettlerAccess.mayChangeOrTell(player.level(), settler, player)) {
            return true;
        }
        Optional<ItemStack> old = settler.getClothing().equip(held.copyWithCount(1));
        if (old.isEmpty()) {
            return false;
        }
        held.consume(1, player);
        if (!old.get().isEmpty() && !player.getInventory().add(old.get())) {
            player.spawnAtLocation(player.level(), old.get());
        }
        return true;
    }

    private static void feed(Settler settler, ServerPlayer player, ItemStack held) {
        ItemStack one = held.copyWithCount(1);
        ItemStack rest = settler.getWork().feed(player.level(), one);
        if (ItemStack.matches(rest, one)) {
            player.sendOverlayMessage(Component.translatable("civmod.settler.full", settler.getName()));
            return;
        }
        held.consume(1, player);
        if (!rest.isEmpty() && !ItemStack.isSameItemSameComponents(rest, one) && !player.getInventory().add(rest)) {
            player.spawnAtLocation(player.level(), rest);
        }
    }
}
