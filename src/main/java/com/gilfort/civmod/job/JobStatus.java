package com.gilfort.civmod.job;

import java.util.Optional;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * Status of a settler's job, shown in the settler GUI.
 */
public enum JobStatus {

    /** Outside work hours or waiting for the first decision. */
    IDLE("idle"),
    /** Walking to or working at the work place. */
    WORKING("working"),
    /** A Clerk standing at its counter. */
    SERVING("serving"),
    /** Fetching a tool. */
    FETCHING_TOOL("fetching_tool"),
    /** Delivering the buffer. */
    DELIVERING("delivering"),
    /** On a fatigue break. */
    PAUSING("pausing"),
    /** A Priest on its way to or at the glowing Center Block. */
    PRAYING("praying"),
    /** No usable tool in the belt or the collect inventory. */
    NO_TOOL("no_tool"),
    /** The Animal Farmer has no food for any animal type it could roll. */
    NO_FOOD("no_food"),
    /** No (reachable) work place. */
    NO_WORK_PLACE("no_work_place"),
    /** Every work place of the job is occupied by another settler today. */
    NO_FREE_WORK_PLACE("no_free_work_place"),
    /** The drop-off inventory is full. */
    DROP_OFF_FULL("drop_off_full"),
    /** The scan found nothing this job can produce. */
    NO_RESOURCES("no_resources"),
    /** Every main resource the scan found is excluded at the JobBlock; checked again every 30 s or when one is included. */
    ALL_EXCLUDED("all_excluded"),
    /** Every main resource the scan found is at its Max at the Home Clerk; checked again every 30 s. */
    MAX_REACHED("max_reached"),
    /** Every main resource the scan found is excluded or at its Max (some of each); checked again every 30 s. */
    NOTHING_TO_PRODUCE("nothing_to_produce"),
    /** No marked mission at or below the settler's skill. */
    NO_MISSION("no_mission"),
    /** A mission is reserved; the settler leaves at the start of the next workday. */
    WAITING_DEPARTURE("waiting_departure"),
    /** Away on a mission. */
    ON_MISSION("on_mission"),
    /** Back from a Villager mission, leading the Villagers to the Mission Board. */
    BRINGING_VILLAGERS("bringing_villagers"),
    /** A producer walking to or crafting at its station. */
    CRAFTING("crafting"),
    /** A producer fetching the inputs of a request. */
    FETCHING_INPUTS("fetching_inputs"),
    /** A producer finds no request it has a checked pattern for. */
    NO_REQUEST("no_request"),
    /** A producer lacks inputs for every request it tried; a Doctor lacks what a patient needs. */
    MISSING_INPUTS("missing_inputs"),
    /** A producer burning fuel finds none of its listed fuels in stock ("Missing: Fuel"). */
    MISSING_FUEL("missing_fuel"),
    /** A Producing Job on "Delivery: Deliveryman" whose inputs are on their way; it works its next priority meanwhile. */
    WAITING_FOR_INPUTS("waiting_for_inputs"),
    /** A Deliveryman walking to or emptying a drop-off ("Collecting – <block>"). */
    COLLECTING("collecting"),
    /** A Deliveryman carrying its load into a store ("Delivering to <Clerk>"). */
    UNLOADING("unloading"),
    /** The store a Deliveryman delivers to is full; it keeps the rest and retries after 30 s. */
    STORAGE_FULL("storage_full"),
    /** A Deliveryman finds no free pickup of its Warehouse. */
    NO_PICKUPS("no_pickups"),
    /**
     * The Job's profile reports its own reason ({@link com.gilfort.civmod.api.BlockingReason}); the status text is the
     * reason. Checked again every 30 s.
     */
    BLOCKED("blocked"),
    /** The JobBlock is not connected to its settlement: the job waits until it connects again. */
    UNCONNECTED("unconnected"),
    /** A Bard playing a stop of its round or its stage act: it holds its instrument. */
    PLAYING("playing"),
    /** A Guard holding its post: walking to its guard point or standing there. */
    GUARDING("guarding"),
    /** A Guard fighting an enemy: it walks to the mob and hits it. */
    FIGHTING("fighting"),
    /** A Doctor treating a patient ("Treating <name>"). */
    TREATING("treating"),
    /** An Undertaker on its way to a corpse ("Fetching <name>"). */
    FETCHING_THE_DEAD("fetching_the_dead"),
    /** An Undertaker carrying a dead settler to its Mortuary ("Carrying <name>"). */
    CARRYING_THE_DEAD("carrying_the_dead"),
    /** An Undertaker holding the ceremony that revives a dead settler ("Reviving <name>"). */
    REVIVING("reviving"),
    /** An Undertaker holding the ceremony at a grave ("Burying <name>"). */
    BURYING("burying"),
    /** An Undertaker on its way to a grave to revive the settler in it ("Going to the grave of <name>"). */
    GOING_TO_A_GRAVE("going_to_a_grave"),
    /** A Teacher at its desk. */
    TEACHING("teaching"),
    /** Writing its knowledge into a Book of Knowledge. */
    WRITING_BOOK("writing_book"),
    /** Reading a Book of Knowledge. */
    READING_BOOK("reading_book"),
    /** Holding an apprentice place: no work of its own. */
    APPRENTICE("apprentice"),
    /** A Researcher studying at its desk. */
    STUDYING("studying"),
    /** A Researcher whose jobs have no improvement it can research further. */
    NOTHING_TO_RESEARCH("nothing_to_research"),
    /** The job's time window is closed: the next job of the list works meanwhile. */
    OUTSIDE_HOURS("outside_hours"),
    /** An Administrator on duty at its Center Block. */
    ADMINISTERING("administering"),
    /** A Netherminer behind the portal. */
    IN_THE_NETHER("in_the_nether");

    /** Network codec. */
    public static final StreamCodec<ByteBuf, JobStatus> STREAM_CODEC = ByteBufCodecs.idMapper(i -> values()[i], JobStatus::ordinal);

    private final String id;

    JobStatus(String id) {
        this.id = id;
    }

    /**
     * @return whether the job can currently not work (the settler switches to its next priority)
     */
    public boolean isBlocked() {
        // NO_REQUEST and MISSING_INPUTS do not block: the next decision tries again (vault Jobs/Craftsperson.md).
        return this == NO_TOOL || this == NO_FOOD || this == NO_WORK_PLACE || this == NO_FREE_WORK_PLACE || this == DROP_OFF_FULL || this == NO_RESOURCES || this == ALL_EXCLUDED || this == MAX_REACHED
                || this == NOTHING_TO_PRODUCE || this == NO_MISSION || this == STORAGE_FULL || this == BLOCKED || this == UNCONNECTED;
    }

    /**
     * The waiting statuses: the job waits for something the player can fix (a tool, a material, room, a work place).
     * The settler window offers "Try again" for exactly these (vault {@code Systems/GUI.md}), and the job topic of small
     * talk names them. No request, Nothing to produce and Pausing are not in it: they check again every decision or are
     * meant to wait.
     *
     * @return whether the job waits on something
     */
    public boolean isWaiting() {
        return this == NO_TOOL || this == NO_FOOD || this == NO_WORK_PLACE || this == NO_FREE_WORK_PLACE || this == DROP_OFF_FULL
                || this == STORAGE_FULL || this == BLOCKED || this == MISSING_INPUTS || this == MISSING_FUEL || this == NO_MISSION;
    }

    /**
     * @return whether the job's buffer waits for room where it goes (not delivered after work)
     */
    public boolean waitsForRoom() {
        return this == DROP_OFF_FULL || this == STORAGE_FULL;
    }

    /**
     * @return whether the settler's own status line names what the status is about (the patient of a Doctor, the dead settler of
     *         an Undertaker); every other job status stands without it there
     */
    public boolean namesSubject() {
        return this == TREATING || this == FETCHING_THE_DEAD || this == CARRYING_THE_DEAD || this == REVIVING || this == BURYING
                || this == GOING_TO_A_GRAVE;
    }

    /**
     * @return the translated status
     */
    public Component displayName() {
        return Component.translatable("civmod.job.status." + id);
    }

    /**
     * @param subject what the status is about (e.g. the block a Deliveryman collects at), if any
     * @return the translated status, naming the subject
     */
    public Component displayName(Optional<Component> subject) {
        return subject.<Component>map(found -> Component.translatable("civmod.job.status." + id + ".of", found)).orElseGet(this::displayName);
    }
}
