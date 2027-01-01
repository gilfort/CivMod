package com.gilfort.civmod.registry;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.DiaryEntryType;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.origin.OriginLine;
import com.gilfort.civmod.origin.OriginText;
import com.gilfort.civmod.origin.Talent;

import net.minecraft.core.Registry;

import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The {@code civmod:diary_entry_type} registry (vault {@code Systems/Chronicle.md}): static, filled at mod load and synced to
 * clients, which build the words of an entry from its type. CivMod registers its own types through the addon API like an addon does.
 */
public final class ModDiaryEntryTypes {

    /** Registry key of {@code civmod:diary_entry_type}. */
    public static final ResourceKey<Registry<DiaryEntryType>> KEY = CivModApi.DIARY_ENTRY_TYPE_REGISTRY;

    /** Deferred register for diary entry types in the {@code civmod} namespace. */
    public static final DeferredRegister<DiaryEntryType> TYPES = CivModApi.diaryEntryTypes(CivMod.MOD_ID);

    /** The diary entry type registry. */
    public static final Registry<DiaryEntryType> REGISTRY = TYPES.makeRegistry(builder -> builder.sync(true));

    /** The first entry of every settler that arrives: the reason and who took it in. It never drops out of a full diary. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> ARRIVAL = TYPES.register("arrival",
            () -> new DiaryEntryType(Diary::arrivalText, false, true));

    /** A part of the past that the settler told in a talk: where it comes from, its family or its turning point. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> ORIGIN_LINE = TYPES.register("origin_line",
            () -> new DiaryEntryType(OriginLine::text, true, false));

    /** The settler has lost its settlement. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> HOMELESS = TYPES.register("homeless",
            () -> DiaryEntryType.of("diary.civmod.homeless"));

    /** A visitor of an inn took the offer and joined the settlement: the reason it came is part of the entry. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> JOINED = TYPES.register("joined",
            () -> new DiaryEntryType(Diary::joinedText, false, false));

    /** The settler had no settlement and was taken in: the entry says how long that settlement has existed. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> NEW_SETTLEMENT = TYPES.register("new_settlement",
            () -> new DiaryEntryType(Diary::newSettlementText, false, false));

    /** A player brought the settler back from the dead with a Totem; the entry names the player. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> NEAR_DEATH = TYPES.register("near_death",
            () -> DiaryEntryType.of("diary.civmod.near_death"));

    /** A Totem of Undying saved the settler on a mission. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> TOTEM_SAVED = TYPES.register("totem_saved",
            () -> DiaryEntryType.of("diary.civmod.totem_saved"));

    /** The first level-up in a Job the upbringing favours has confirmed the talent. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> TALENT = TYPES.register("talent",
            () -> new DiaryEntryType(Talent::confirmationText, false, false));

    /** The settler showed its favourite meal: it told it in a talk or ate it for the first time. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> FAVOURITE_MEAL = TYPES.register("favourite_meal",
            () -> new DiaryEntryType(Diary::favouriteMealText, false, false));

    /** A Researcher's study brought a surprise: it advanced an improvement nobody chose. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> RESEARCH_SURPRISE = TYPES.register("research_surprise",
            () -> new DiaryEntryType(Diary::researchSurpriseText, false, false));

    /** A settler was born here: the entry of the child, with its settlement, parents and generation. It never drops out. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> BORN = TYPES.register("born",
            () -> new DiaryEntryType(OriginText::born, false, true));

    /** The entry of a child whose mother has died, with her name. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> MOTHER_DIED = TYPES.register("mother_died",
            () -> DiaryEntryType.of("diary.civmod.mother_died"));

    /** The entry of a child whose father has died, with his name. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> FATHER_DIED = TYPES.register("father_died",
            () -> DiaryEntryType.of("diary.civmod.father_died"));

    /** The entry of a parent whose child was born, with the child's name. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> CHILD_BORN = TYPES.register("child_born",
            () -> DiaryEntryType.of("diary.civmod.child_born"));

    /** A child has grown up: its own entry. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> GROWN_UP = TYPES.register("grown_up",
            () -> DiaryEntryType.of("diary.civmod.grown_up"));

    /** The entry of a parent whose child has grown up, with the child's name. */
    public static final DeferredHolder<DiaryEntryType, DiaryEntryType> CHILD_GROWN_UP = TYPES.register("child_grown_up",
            () -> DiaryEntryType.of("diary.civmod.child_grown_up"));

    private ModDiaryEntryTypes() {
    }

    /**
     * @param modEventBus the mod event bus
     */
    public static void register(IEventBus modEventBus) {
        TYPES.register(modEventBus);
    }
}
