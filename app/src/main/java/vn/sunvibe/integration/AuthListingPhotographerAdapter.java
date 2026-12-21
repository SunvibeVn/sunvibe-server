package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccountUseCase;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerFacts;

import java.util.List;

/**
 * Cross-module composition (listing-publish E06-S11 spec 5.7; ADR-009): answers listing-service's photographers with
 * auth-service's published {@link ActiveStaffAccountUseCase}. Listing calls it only for the Sale in charge of a listing,
 * and the names never reach a log.
 */
@Component
@RequiredArgsConstructor
public class AuthListingPhotographerAdapter implements PhotographerDirectoryPort {

    private final ActiveStaffAccountUseCase accounts;

    @Override
    public boolean isActiveStaff(String userId) {
        return accounts.isActiveStaff(userId);
    }

    @Override
    public List<PhotographerFacts> activeStaff() {
        return accounts.listActiveStaff().stream()
                .map(account -> new PhotographerFacts(account.userId(), account.fullName()))
                .toList();
    }
}
