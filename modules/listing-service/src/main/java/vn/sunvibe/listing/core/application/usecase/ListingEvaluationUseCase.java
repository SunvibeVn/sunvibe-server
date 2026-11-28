package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case - one run of the listing job (listing-publish E06-S7c spec E06S7c-D2; ADR-012 decision 6): every listing with
 * a publication row evaluated, each changed public fingerprint stored with the listing's signal. Its one caller is
 * {@code ListingEvaluationJob} (E06S7c-D12); no HTTP path reaches it.
 */
public interface ListingEvaluationUseCase {

    void runOnce();
}
