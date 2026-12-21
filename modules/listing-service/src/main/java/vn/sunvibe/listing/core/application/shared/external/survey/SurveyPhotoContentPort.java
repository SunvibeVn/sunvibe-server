package vn.sunvibe.listing.core.application.shared.external.survey;

/**
 * Port - survey's yes or no for a file (ADR-013 decision 1: a survey photo never becomes a listing photo; listing-publish
 * BR-5; E06-S12 spec 5.7). Read-only, in the caller's transaction, for a command that has checked its caller. It says
 * nothing about which photo it is.
 */
public interface SurveyPhotoContentPort {

    /**
     * Whether a file with the hash is the source or a processed copy of any survey photo whose bytes arrived, whatever
     * became of the photo. A failure propagates.
     *
     * @throws IllegalArgumentException anything else than 64 lower-case hex characters, before any read
     */
    boolean isSurveyPhoto(String sha256);
}
