package vn.sunvibe.shared.crypto;

/**
 * A stored value that no configured key reads: its key is gone, or the value was changed or cut. The message never holds
 * the value.
 */
public class UnreadableCiphertextException extends IllegalStateException {

    public UnreadableCiphertextException(String message) {
        super(message);
    }

    public UnreadableCiphertextException(String message, Throwable cause) {
        super(message, cause);
    }
}
