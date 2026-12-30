package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.improvement.Learning;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModDataComponents;

import net.minecraft.world.item.ItemStack;

/**
 * Writing and reading a Book of Knowledge (vault {@code Systems/Job Improvements.md}). The book lies in the settler's pockets;
 * the settler works on it in its work time at the JobBlock of its first Job, instead of the job work. Taking the book out or
 * losing every Job stops it.
 */
final class SettlerBookStudy {

    private static final double REACH_BLOCKS = 2.0;

    private final SettlerWork shell;
    private final Settler settler;
    private final SettlerMovement movement;
    private @Nullable BookTask task;

    SettlerBookStudy(SettlerWork shell, SettlerMovement movement) {
        this.shell = shell;
        this.settler = shell.settler();
        this.movement = movement;
    }

    Optional<BookTask> task() {
        return Optional.ofNullable(task);
    }

    void restore(Optional<BookTask> saved) {
        task = saved.orElse(null);
    }

    /** Takes a copy of one book into the pockets, if there is something to do with it. */
    BookOffer offer(ItemStack held) {
        if (settler.getJobs().isEmpty()) {
            return BookOffer.NO_JOB;
        }
        if (book().isPresent()) {
            return BookOffer.BUSY;
        }
        Knowledge knowledge = BookOfKnowledgeItem.knowledge(held);
        if (knowledge.isEmpty() && Knowledge.of(settler.getImprovements()).isEmpty()) {
            return BookOffer.NOTHING_TO_WRITE;
        }
        if (!knowledge.isEmpty() && !teachesSomething(knowledge)) {
            return BookOffer.NOTHING_NEW;
        }
        for (int slot = Settler.POCKETS_START; slot < Settler.POCKETS_START + Settler.POCKETS_SIZE; slot++) {
            if (settler.getInventory().getItem(slot).isEmpty()) {
                UUID mark = UUID.randomUUID();
                ItemStack book = held.copyWithCount(1);
                book.set(ModDataComponents.BOOK_TASK.get(), mark);
                task = new BookTask(mark, 0);
                settler.getInventory().setItem(slot, book);
                return BookOffer.TAKEN;
            }
        }
        return BookOffer.NO_FREE_SLOT;
    }

    private boolean teachesSomething(Knowledge knowledge) {
        return knowledge.tiers().entrySet().stream().anyMatch(job -> job.getValue().entrySet().stream()
                .anyMatch(entry -> Learning.isNew(settler, job.getKey(), entry.getKey(), entry.getValue())));
    }

    /** The book being written or read; a task whose book is gone ends here. */
    private Optional<ItemStack> book() {
        BookTask current = task;
        if (current == null) {
            return Optional.empty();
        }
        for (ItemStack stack : settler.getInventory().getItems()) {
            if (current.book().equals(stack.get(ModDataComponents.BOOK_TASK.get()))) {
                return Optional.of(stack);
            }
        }
        task = null;
        return Optional.empty();
    }

    /** @return whether the settler carries a written book it is not reading */
    boolean hasWrittenBook() {
        BookTask current = task;
        return settler.getInventory().getItems().stream().anyMatch(stack -> stack.getItem() instanceof BookOfKnowledgeItem
                && !BookOfKnowledgeItem.knowledge(stack).isEmpty()
                && (current == null || !current.book().equals(stack.get(ModDataComponents.BOOK_TASK.get()))));
    }

    /**
     * @param dayTime the day time
     * @return the Job at whose JobBlock the settler writes or reads then (the first one inside its hours), empty if it has
     *         nothing to do with a book
     */
    Optional<SettlerJob> desk(long dayTime) {
        if (book().isEmpty()) {
            return Optional.empty();
        }
        if (settler.getJobs().isEmpty()) {
            task = null;
            return Optional.empty();
        }
        return settler.getJobs().stream().filter(job -> job.openAt(dayTime)).findFirst();
    }

    /** The way to the desk; once there the settler stays. */
    BodyStep walk(SettlerJob desk) {
        return new BodyStep.Walk(Activity.STUDY, desk.jobBlock(), REACH_BLOCKS);
    }

    /** @return the status of the desk's job while the settler works on the book */
    JobStatus status() {
        return book().map(book -> BookOfKnowledgeItem.knowledge(book).isEmpty() ? JobStatus.WRITING_BOOK : JobStatus.READING_BOOK)
                .orElse(JobStatus.IDLE);
    }

    /** The part of the book in every decision: the time at the desk since the last one counts. */
    void observe(Activity activity) {
        if (activity == Activity.STUDY && movement.isAtTarget() && !shell.hasPendingCatchUp()) {
            spend(SettlerWork.DECISION_INTERVAL);
        }
    }

    /**
     * Simulates an hour of missed work.
     *
     * @param workTicks the work time of the hour
     * @param dayTime   the simulated day time
     * @return the part of it the book took
     */
    long catchUp(long workTicks, long dayTime) {
        return desk(dayTime).isPresent() ? spend(workTicks) : 0;
    }

    /** Works on the book for some time and finishes it when it is enough. */
    private long spend(long ticks) {
        Optional<ItemStack> found = book();
        BookTask current = task;
        if (found.isEmpty() || current == null) {
            return 0;
        }
        ItemStack book = found.get();
        Knowledge knowledge = BookOfKnowledgeItem.knowledge(book);
        int needed = knowledge.isEmpty() ? BookRules.get().writeTicks() : BookRules.get().readTicks();
        int used = (int) Math.max(0, Math.min(ticks, needed - current.ticks()));
        if (current.ticks() + used < needed) {
            task = new BookTask(current.book(), current.ticks() + used);
            return used;
        }
        task = null;
        book.remove(ModDataComponents.BOOK_TASK.get());
        if (knowledge.isEmpty()) {
            BookOfKnowledgeItem.write(book, Knowledge.of(settler.getImprovements()));
        } else {
            knowledge.tiers().forEach((job, improvements) -> improvements.forEach((id, tier) -> Learning.teach(settler, job, id, tier)));
        }
        settler.getInventory().setChanged();
        settler.getJobs().stream().findFirst().ifPresent(job -> shell.setStatus(job.jobBlock(), JobStatus.IDLE));
        return used;
    }
}
