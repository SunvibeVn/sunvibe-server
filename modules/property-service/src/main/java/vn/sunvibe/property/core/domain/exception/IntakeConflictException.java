package vn.sunvibe.property.core.domain.exception;

/**
 * A row an index refused, because a concurrent command stored its twin first, or one that another command held for too long
 * where the spec answers a conflict (property-create intake spec 5.3, paper-owner spec 6.1).
 */
public class IntakeConflictException extends RuntimeException {

    private static final String MESSAGE = "A concurrent command changed the intake.";

    /** For a wait that ended: with its cause, the transaction of the command would answer that wait in its own way. */
    public IntakeConflictException() {
        super(MESSAGE);
    }

    public IntakeConflictException(Throwable cause) {
        super(MESSAGE, cause);
    }
}
