package vn.sunvibe.property.core.application.usecase.intake;

/**
 * Use Case - what nobody uses of a landlord ends, and after 30 days it is erased (property-create paper-owner spec 4.2; BR-23).
 * It runs whether or not the intake and the paper path are on, because forgetting is a duty of what was stored before.
 */
public interface LandlordPartyCleanupUseCase {

    /** One run over all that is due; what a limit leaves is due on the next one. Never inside another transaction. */
    Result run();

    /**
     * How many rows a run changed, and no more about them.
     *
     * @param voided       evidence that waited on an intake whose survey no longer counts
     * @param discarded    landlord records that nobody uses, so their phones are free
     * @param forgotten    discarded records that lost their name and phone
     * @param typedCleared evidence that lost its typed name and phone
     * @param skipped      leads, records and evidence that somebody else held
     * @param failed       those that could not be written, or looked for
     * @param more         a limit ended the run before everything that was due had its turn
     */
    record Result(int voided, int discarded, int forgotten, int typedCleared, int skipped, int failed, boolean more) {
    }
}
