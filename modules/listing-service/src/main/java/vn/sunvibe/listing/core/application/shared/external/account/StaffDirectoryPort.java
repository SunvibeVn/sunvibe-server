package vn.sunvibe.listing.core.application.shared.external.account;

import java.util.Collection;
import java.util.Map;

/**
 * Port - the display names of staff accounts (listing-publish E06-S9 spec E06S9-D13; ADR-009), asked only for the staff
 * ids of listing's own takedown and archive rows (E06S9-D2), of the history rows of a listing the caller may read
 * (listing-publish E06S16a-D7), of the photographers of a revision's photos, for the same readers (listing-publish E06-S11
 * spec 4.1), and of a listing's current Sale, for a caller who may read the listing (listing BR-5), for the code lookup
 * (listing-detail E07S15b-D6, D9), each name only where the caller may see it. The names never reach a log.
 */
public interface StaffDirectoryPort {

    /**
     * The display name of each staff id the directory knows; an unknown id is left out. An empty question costs no
     * lookup.
     */
    Map<String, String> displayNames(Collection<String> userIds);
}
