package vn.sunvibe.property.core.application.shared.external.lead;

/**
 * What is known about a lead's phone, without the phone.
 *
 * @param samePhone  the phone asked about is the lead's
 * @param staffPhone the lead's phone belongs to a staff account, or nobody could say that it does not
 */
public record LeadPhoneFacts(boolean samePhone, boolean staffPhone) {
}
