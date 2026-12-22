package vn.sunvibe.auth.core.application.usecase.user;

/** Moves the stored ID card numbers from retired keys to the active ones (SV-223, scripts/ops/README.md section 15). */
public interface IdCardKeyRotationUseCase {

    /** Rewrites the next batch of accounts. Safe to stop and to repeat at any moment, also on several instances. */
    IdCardKeyRotationResult execute();
}
