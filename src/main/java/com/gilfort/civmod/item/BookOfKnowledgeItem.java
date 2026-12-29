package com.gilfort.civmod.item;

import java.util.Comparator;
import java.util.Map;
import java.util.function.Consumer;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.registry.ModDataComponents;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;

/**
 * The Book of Knowledge (vault {@code Systems/Job Improvements.md}): empty until a settler writes its job improvements into it,
 * then another settler reads it. Reading does not use it up. The clicks are handled by the settler.
 */
public class BookOfKnowledgeItem extends Item {

    /**
     * @param properties item properties
     */
    public BookOfKnowledgeItem(Properties properties) {
        super(properties);
    }

    /**
     * @param book a Book of Knowledge
     * @return what is written in it, empty knowledge for an empty book
     */
    public static Knowledge knowledge(ItemStack book) {
        return book.getOrDefault(ModDataComponents.KNOWLEDGE.get(), new Knowledge(Map.of()));
    }

    /**
     * Writes into a book. A written book glints.
     *
     * @param book      a Book of Knowledge
     * @param knowledge what it holds from now on
     */
    public static void write(ItemStack book, Knowledge knowledge) {
        book.set(ModDataComponents.KNOWLEDGE.get(), knowledge);
        book.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
    }

    /**
     * Adds a tier to every written book in a container; the higher tier stays.
     *
     * @param container   where the books are
     * @param job         the Job
     * @param improvement the id of the improvement
     * @param tier        the tier
     */
    public static void addTier(Container container, Job job, Identifier improvement, int tier) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack book = container.getItem(slot);
            if (book.getItem() instanceof BookOfKnowledgeItem && !knowledge(book).isEmpty()) {
                book.set(ModDataComponents.KNOWLEDGE.get(), knowledge(book).with(job, improvement, tier));
                container.setChanged();
            }
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
        Knowledge knowledge = knowledge(stack);
        lines.accept(Component.translatable(knowledge.isEmpty() ? "civmod.tooltip.book.empty" : "civmod.tooltip.book.written")
                .withStyle(ChatFormatting.DARK_GRAY));
        knowledge.tiers().entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparing(Job::id)))
                .forEach(job -> job.getValue().entrySet().stream().sorted(Map.Entry.comparingByKey())
                        .forEach(entry -> lines.accept(Component.translatable("civmod.tooltip.book.line", job.getKey().displayName(),
                                Improvement.name(entry.getKey()), Component.translatable("enchantment.level." + entry.getValue()))
                                .withStyle(ChatFormatting.GRAY))));
    }
}
