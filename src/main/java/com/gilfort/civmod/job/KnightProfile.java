package com.gilfort.civmod.job;

/**
 * The Knight, a Specialization of the Guard unlocked by a shield (vault {@code Jobs/Knight.md}, spec #425). It draws enemies off
 * civilians ({@link KnightProtection}); everything else it does as the Guard.
 */
public final class KnightProfile implements GuardSpecializationProfile {

    @Override
    public boolean protectsCivilians() {
        return true;
    }
}
