package vn.sunvibe.property.core.application.shared.external.agreement;

import java.util.Set;

/**
 * Whether units have an unfinished brokerage agreement, owned by brokerage-service; the adapter lives in the app module
 * (ADR-009). It joins the caller's transaction.
 */
public interface UnitAgreementPort {

    /**
     * Whether one of these units has an unfinished agreement of any type; no for an empty set. A failure reads as yes.
     * The caller's transaction may then only roll back, so a caller that gets yes refuses and writes nothing more
     * (property-create paper-owner spec 4.4).
     */
    boolean anyUnfinished(Set<String> unitIds);
}
