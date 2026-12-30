package vn.sunvibe.property.core.domain.model.party;

/**
 * What earlier checks left about the phone of a lead, whatever landlord record they were about (property-create paper-owner
 * spec 4.4). Either one keeps that phone from being an independent number.
 *
 * @param staffSentLead a check, also a refused or cancelled one, or an answer about old confirmations heard that staff sent the
 *                      lead
 * @param dropped       the lead's phone stopped counting when a landlord record gave up its phone, and nobody took it back
 */
public record LeadPhoneMarks(boolean staffSentLead, boolean dropped) {
}
