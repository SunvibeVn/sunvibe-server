package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.role.OwnerAccountUseCase;
import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerAccountPort;

/**
 * Cross-module composition (ADR-009): answers brokerage-service's two questions about an account, whether a signed-in caller
 * may answer as an owner and whether the landlord of a home is no staff account (brokerage-agreement BR-4), with
 * auth-service's published owner standing. It only forwards the answer, and joins the caller's transaction.
 */
@Component
@RequiredArgsConstructor
public class AuthOwnerAccountAdapter implements OwnerAccountPort {

    private final OwnerAccountUseCase owners;

    @Override
    public boolean eligibleOwner(String userId) {
        return owners.ownerStanding(userId).eligible();
    }

    @Override
    public boolean nonStaffAccount(String userId) {
        return owners.ownerStanding(userId).nonStaffAccount();
    }
}
