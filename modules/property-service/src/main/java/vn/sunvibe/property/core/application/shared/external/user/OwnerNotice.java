package vn.sunvibe.property.core.application.shared.external.user;

/** The notices an account gets about an owner link (property-create intake D5-7, A-12). */
public enum OwnerNotice {
    OWNER_CONFIRMED,
    OWNER_WITHDRAWN,
    OWNER_CHECK_REFUSED,
    /**
     * Staff recorded a withdrawal of the landlord (property-create BR-30; paper-owner spec 9.1). Never in place of
     * {@link #OWNER_WITHDRAWN}, which says that the account itself withdrew.
     */
    OWNER_WITHDRAWAL_RECORDED
}
