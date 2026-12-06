package vn.sunvibe.listing.core.application.shared.external.property;

import java.util.Optional;

/**
 * Port - property's public catalog read of one ward by its official code (listing-detail E07-S1 spec E07S1-D2, D16;
 * ADR-009): the anonymous detail answer's place names and ward kind. Public reference data, the same the catalog
 * answers anonymously. A plain read that joins the caller's transaction.
 */
public interface WardCatalogPort {

    /** The ward with its kind and its province; empty for a code the catalog does not know. */
    Optional<WardFacts> ward(String wardCode);
}
