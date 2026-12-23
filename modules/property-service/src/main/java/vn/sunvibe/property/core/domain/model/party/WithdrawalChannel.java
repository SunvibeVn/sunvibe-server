package vn.sunvibe.property.core.domain.model.party;

/**
 * How a landlord's withdrawal or stop reached staff (property-create paper-owner spec 4.7). The values are those of
 * brokerage-service's enum of this name; feature modules share no class (ADR-009).
 */
public enum WithdrawalChannel {
    PHONE_CALL,
    IN_PERSON,
    MESSAGE,
    EMAIL,
    OTHER
}
