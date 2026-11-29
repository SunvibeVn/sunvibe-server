package vn.sunvibe.listing.core.application.shared.external.account;

import java.util.Collection;
import java.util.Map;

/**
 * Port - the display names of staff accounts (listing-publish E06-S9 spec E06S9-D13; ADR-009), asked only for the staff
 * ids of listing's own takedown and archive rows that the caller may see (E06S9-D2). The names never reach a log.
 */
public interface StaffDirectoryPort {

    /**
     * The display name of each staff id the directory knows; an unknown id is left out. An empty question costs no
     * lookup.
     */
    Map<String, String> displayNames(Collection<String> userIds);
}
