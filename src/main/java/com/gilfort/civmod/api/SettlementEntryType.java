package com.gilfort.civmod.api;

import java.util.List;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;

import net.minecraft.network.chat.Component;

/**
 * A kind of line of the Settlement Chronicle (vault {@code Systems/Chronicle.md}). A line saves only its type id, a list of text
 * parameters and the settlement day; the words are built from the type when somebody reads it, in the language of the reader.
 * Register a type in the {@code civmod:settlement_entry_type} registry ({@link CivModApi#settlementEntryTypes}) and write lines
 * with {@link CivModApi#addSettlementEntry}.
 *
 * @param text builds the third-person text of a line from its parameters; it runs on the client, so it must not touch the world
 */
@ApiStatus.Experimental
public record SettlementEntryType(Function<List<String>, Component> text) {

    /**
     * @param langKey the language key of the line; the parameters are its arguments, in order
     * @return the type
     */
    public static SettlementEntryType of(String langKey) {
        return new SettlementEntryType(params -> Component.translatable(langKey, params.toArray()));
    }
}
