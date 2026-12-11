package com.gilfort.civmod.settlement;

import java.util.Optional;

import net.minecraft.util.StringUtil;

/**
 * The rule for a settlement name a player types: control characters and section signs are dropped, the ends are stripped, and
 * what is left has 1 to {@value #MAX_LENGTH} characters.
 */
public final class SettlementNaming {

    /** The longest name a player may give. */
    public static final int MAX_LENGTH = 24;

    private SettlementNaming() {
    }

    /**
     * @param typed a name as a client sent it
     * @return the name to keep, empty if nothing is left of it or it is too long
     */
    public static Optional<String> clean(String typed) {
        String name = StringUtil.filterText(typed).strip();
        return name.isEmpty() || name.length() > MAX_LENGTH ? Optional.empty() : Optional.of(name);
    }
}
