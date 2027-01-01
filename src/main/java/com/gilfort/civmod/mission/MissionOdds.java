package com.gilfort.civmod.mission;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * What a settler takes with it changes about the chances of a mission (vault {@code Systems/Mission Jobs.md}). The server
 * works it out from the settler's inventory ({@code job.MissionEquipment}); the server's roll and the board window apply it
 * after the job's own hooks.
 *
 * @param deathCut     the share of the death chance the equipment takes away, {@code 0..1}
 * @param deathFloor   a death chance the equipment pushed below this counts as 0
 * @param successBonus what the provisions it took add to the success chance, {@code 0..1}
 */
public record MissionOdds(double deathCut, double deathFloor, double successBonus) {

    /** A settler with nothing that counts. */
    public static final MissionOdds NONE = new MissionOdds(0.0, 0.0, 0.0);

    /** Network codec. */
    public static final StreamCodec<ByteBuf, MissionOdds> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, MissionOdds::deathCut,
            ByteBufCodecs.DOUBLE, MissionOdds::deathFloor,
            ByteBufCodecs.DOUBLE, MissionOdds::successBonus,
            MissionOdds::new);

    /**
     * @param bonus what provisions add to the success chance
     * @return these odds with that bonus
     */
    public MissionOdds withSuccessBonus(double bonus) {
        return new MissionOdds(deathCut, deathFloor, bonus);
    }

    /**
     * The equipment cuts the death chance first; then the bonus raises success, up to 100 %, and death keeps at most what
     * success leaves.
     *
     * @param chances the chances without what the settler takes
     * @return the chances with it
     */
    public MissionRules.Chances apply(MissionRules.Chances chances) {
        double death = chances.death();
        if (deathCut > 0.0) {
            death *= 1.0 - Math.min(deathCut, 1.0);
            death = death < deathFloor ? 0.0 : death;
        }
        double success = Math.min(chances.success() + successBonus, 1.0);
        return new MissionRules.Chances(success, Math.min(death, 1.0 - success));
    }
}
