package vn.sunvibe.property.core.application.exception;

/**
 * {@link IntakeError#CASE_NOT_ALLOWED} for a checker who had a part in one of the sides and tried to say something about the
 * two owners. It carries what the row of the access log names (property-create paper-owner spec 9.2); the message and the
 * answer say nothing of it.
 */
public class CaseAnswerDeniedException extends IntakeRefusedException {

    private final String leadId;
    private final String intakeId;
    private final String partyIdOrNull;

    public CaseAnswerDeniedException(String leadId, String intakeId, String partyIdOrNull) {
        super(IntakeError.CASE_NOT_ALLOWED);
        this.leadId = leadId;
        this.intakeId = intakeId;
        this.partyIdOrNull = partyIdOrNull;
    }

    public String leadId() {
        return leadId;
    }

    public String intakeId() {
        return intakeId;
    }

    /** The landlord record of the evidence on that intake; null for an account's. */
    public String partyIdOrNull() {
        return partyIdOrNull;
    }
}
