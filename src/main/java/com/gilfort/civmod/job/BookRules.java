package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.RulesLoader;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.util.ExtraCodecs;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * How long writing and reading a Book of Knowledge take, from {@code data/<namespace>/civmod_knowledge_book/rules.json}.
 *
 * @param writeTicks working time to write a book, in ticks
 * @param readTicks  working time to read a book, in ticks
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record BookRules(int writeTicks, int readTicks) {

    private static final BookRules FALLBACK = new BookRules(2000, 2000);
    private static final Codec<BookRules> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            ExtraCodecs.POSITIVE_INT.fieldOf("write_ticks").forGetter(BookRules::writeTicks),
            ExtraCodecs.POSITIVE_INT.fieldOf("read_ticks").forGetter(BookRules::readTicks)
    ).apply(instance, BookRules::new));

    private static BookRules current = FALLBACK;

    /** @return the rules in use */
    public static BookRules get() {
        return current;
    }

    /**
     * @param files the rules files in pack order, the last one counts
     * @return the merged rules
     */
    public static BookRules merge(List<JsonElement> files) {
        return files.isEmpty() ? FALLBACK : CODEC.parse(JsonOps.INSTANCE, files.getLast()).getOrThrow();
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(CivMod.id("knowledge_book"), new RulesLoader<>(FileToIdConverter.json("civmod_knowledge_book"),
                "Book of Knowledge rules", BookRules::merge, FALLBACK, rules -> current = rules));
    }
}
