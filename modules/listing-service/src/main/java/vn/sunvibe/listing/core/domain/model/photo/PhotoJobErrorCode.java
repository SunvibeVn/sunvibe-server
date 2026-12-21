package vn.sunvibe.listing.core.domain.model.photo;

/**
 * Why a run of a photo's processing did not make it READY (listing-publish E06-S12 spec 5.1, 5.6): stored in the job's
 * row and logged. No answer holds one: a FAILED photo is removed and added again whatever the cause was.
 */
public enum PhotoJobErrorCode {
    /** The listing quarantine does not hold the photo's source. */
    SOURCE_MISSING,
    /** The source is not the file that was received. */
    SOURCE_HASH_MISMATCH,
    /** The source waited too long to be used. */
    SOURCE_EXPIRED,
    /** The listing's store did not answer. */
    STORE_UNAVAILABLE,
    /** The scanner did not answer. */
    SCANNER_SILENT,
    /** The scanner could not check the whole file within its limits. */
    SCAN_CONDITION,
    /** The listing's processor did not answer. */
    PROCESSOR_UNAVAILABLE,
    /** The processor stopped the file at one of its limits. */
    PROCESSOR_LIMIT,
    /** What the processor answered failed its checks. */
    PROCESSOR_OUTPUT_REFUSED,
    /** The last attempt ended before it could finish the photo. */
    ATTEMPTS_USED_UP,
    /** The photo no longer waits for its processing. */
    NOT_WAITING
}
