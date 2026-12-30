package vn.sunvibe.auth.core.application.service.role;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.auth.core.application.usecase.role.OwnerStanding;
import vn.sunvibe.auth.core.application.usecase.role.OwnerStandingUseCase;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.policy.role.OwnerStandingPolicy;
import vn.sunvibe.auth.core.domain.repository.user.AccountStanding;
import vn.sunvibe.auth.core.domain.repository.user.AccountStandingRepository;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read 4 of ADR-012 decision 2: the owner standing of a set of accounts with the eligibility of
 * {@link OwnerAccountService#ownerStanding}, through {@link OwnerStandingPolicy}. Per chunk, the standings in one
 * statement, then the role names of every account found in another, whether it may sign in or not: whether an account is a
 * staff account does not depend on its status (brokerage-agreement BR-3(d)). A chunk in which no id has a row runs no
 * role statement.
 */
@Service
@RequiredArgsConstructor
public class OwnerStandingService implements OwnerStandingUseCase {

    private static final int CHUNK = 250;

    /** The standing of an id with no row, as {@link OwnerAccountService#ownerStanding} answers it. */
    private static final int NO_ROW = -1;

    private final AccountStandingRepository accounts;

    @Transactional(readOnly = true)
    @Override
    public Map<String, OwnerStanding> ownerStandings(Collection<String> userIds) {
        List<String> distinct = List.copyOf(new LinkedHashSet<>(List.copyOf(userIds)));
        Map<String, OwnerStanding> answered = new HashMap<>();
        for (int from = 0; from < distinct.size(); from += CHUNK) {
            answered.putAll(chunk(distinct.subList(from, Math.min(from + CHUNK, distinct.size()))));
        }
        return Map.copyOf(answered);
    }

    private Map<String, OwnerStanding> chunk(List<String> userIds) {
        List<UserId> ids = userIds.stream().map(UserId::from).toList();
        Map<UserId, AccountStanding> found = accounts.findStandings(ids);
        Map<UserId, Set<String>> roles = accounts.findRoleNames(found.keySet());
        Map<String, OwnerStanding> answered = new HashMap<>();
        for (UserId id : ids) {
            answered.put(id.getValue(), standing(found.get(id), roles.getOrDefault(id, Set.of())));
        }
        return answered;
    }

    private static OwnerStanding standing(AccountStanding rowOrNull, Set<String> roleNames) {
        if (rowOrNull == null) {
            return new OwnerStanding(false, false, NO_ROW);
        }
        boolean nonStaffAccount = !OwnerStandingPolicy.holdsStaffRole(roleNames);
        return new OwnerStanding(nonStaffAccount && OwnerStandingPolicy.mayAuthenticate(rowOrNull), nonStaffAccount,
                rowOrNull.signInLosses());
    }
}
