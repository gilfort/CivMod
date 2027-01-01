package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The Totem of Undying a settler takes on a mission (vault {@code Systems/Mission Jobs.md}). The player gives it to the
 * settler; a Totem in the offhand or the pockets counts.
 */
public final class MissionTotem {

    private MissionTotem() {
    }

    /**
     * @param settler a settler
     * @return whether it carries a Totem that would save it on a mission
     */
    public static boolean carries(Settler settler) {
        return find(settler).isPresent();
    }

    /**
     * Uses up one carried Totem and writes of it into the diary.
     *
     * @param settler a settler whose mission roll is death
     * @return whether it carried a Totem
     */
    static boolean use(Settler settler) {
        Optional<ItemStack> totem = find(settler);
        totem.ifPresent(stack -> {
            stack.shrink(1);
            settler.getInventory().setChanged();
            Diary.add(settler, ModDiaryEntryTypes.TOTEM_SAVED.get(), List.of());
        });
        return totem.isPresent();
    }

    /** The offhand first, then the pockets. */
    private static Optional<ItemStack> find(Settler settler) {
        SimpleContainer inventory = settler.getInventory();
        return IntStream.concat(IntStream.of(Settler.OFFHAND),
                        IntStream.range(Settler.POCKETS_START, Settler.POCKETS_START + Settler.POCKETS_SIZE))
                .mapToObj(inventory::getItem).filter(stack -> stack.is(Items.TOTEM_OF_UNDYING)).findFirst();
    }
}
