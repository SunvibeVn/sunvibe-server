package vn.sunvibe.listing.core.domain.repository;

/**
 * A job one run has just taken (listing-publish E06-S12 spec 5.3, 5.4): which photo, whose, the token every later change
 * of the job must show, the attempts with this one counted, and how often earlier runs hit a limit of the scan or of the
 * processor.
 */
public record PhotoJobClaim(String photoId, String uploadedBy, String leaseToken, int attempts, int limitHits) {
}
