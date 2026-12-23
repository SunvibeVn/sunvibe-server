package vn.sunvibe.auth.core.application.usecase.staff;

/**
 * An active staff account, as published to other modules (listing-publish E06-S11 spec 5.7): its id and full name only.
 * No role, phone, e-mail, username or account state.
 */
public record ActiveStaffAccount(String userId, String fullName) {
}
