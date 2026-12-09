package com.gilfort.civmod.datagen;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.datagen.handbook.HandbookDatagen;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.data.event.GatherDataEvent;

/**
 * Registers CivMod's data providers for {@code ./gradlew runData}. The output goes to {@code src/generated/resources}
 * and is committed, so a normal build needs no data run. The providers write data that would be tedious to keep by hand:
 * families of recipes, and the Handbook with its numbers taken from the code.
 * <p>
 * The data run needs Modonomicon, which every dev run loads. This class also loads in the game, where Modonomicon may be
 * missing, so it names no Modonomicon type itself.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CivModDataGenerators {

    private CivModDataGenerators() {
    }

    @SubscribeEvent
    static void onGatherData(GatherDataEvent.Client event) {
        event.createProvider(ConcreteMixerRecipes::new);
        event.createProvider(FloristRecipes::new);
        HandbookDatagen.add(event);
    }
}
