package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.service.intake.IntakeOwners.Standings;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingFacts;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.ownership.OwnerStanding;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The standing of owners, one by one and as a set (property-create paper-owner spec 4.9, 7.5). */
class IntakeOwnersTest {

    private static final OwnerRef ACCOUNT = OwnerRef.user("01ACCOUNT");
    private static final OwnerRef OTHER_ACCOUNT = OwnerRef.user("01OTHERACCOUNT");
    private static final OwnerRef RECORD = OwnerRef.party("01RECORD");
    private static final OwnerRef OTHER_RECORD = OwnerRef.party("01OTHERRECORD");
    private static final String PHONE = "+84837000001";
    private static final String OTHER_PHONE = "+84837000002";

    private final Map<String, OwnerStandingFacts> accounts = new HashMap<>();
    private final Map<String, LandlordStandingFacts> records = new HashMap<>();
    private final Map<String, Boolean> staffPhones = new HashMap<>();
    private RuntimeException phoneFailure;
    private final List<String> calls = new ArrayList<>();
    private final IntakeOwners owners = new IntakeOwners(only(InventoryReadRepository.class, "none", args -> null),
            only(UserDirectoryPort.class, "ownerStanding", args -> {
                calls.add("account " + args[0]);
                return accounts.get((String) args[0]);
            }), ids -> {
                calls.add("accounts " + new TreeSet<>(ids));
                return present(accounts, ids);
            }, phones -> {
                calls.add("phones " + new TreeSet<>(phones));
                if (phoneFailure != null) {
                    throw phoneFailure;
                }
                return present(staffPhones, phones);
            }, only(LandlordPartyDomainRepository.class, "findStandings", args -> {
                List<String> ids = ((Collection<?>) args[0]).stream().map(id -> ((LandlordPartyId) id).getValue()).toList();
                calls.add("records " + new TreeSet<>(ids));
                return List.copyOf(present(records, ids).values());
            }));

    private static <T> Map<String, T> present(Map<String, T> answers, Collection<String> asked) {
        Map<String, T> found = new HashMap<>(answers);
        found.keySet().retainAll(asked);
        return found;
    }

    /** The interface with this one method; any other call fails the test. */
    private static <T> T only(Class<T> type, String method, Function<Object[], Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, called, args) -> {
            if (!called.getName().equals(method)) {
                throw new AssertionError("Not expected: " + called.getName());
            }
            return answer.apply(args);
        }));
    }

    private void account(OwnerRef owner, boolean eligible, int losses) {
        accounts.put(owner.id(), new OwnerStandingFacts(eligible, losses));
    }

    /** An active record; its phone, when it has one, is nobody's on the staff. */
    private void record(OwnerRef owner, int stops, String phoneOrNull) {
        record(owner, stops, phoneOrNull, false);
    }

    private void record(OwnerRef owner, int stops, String phoneOrNull, boolean discarded) {
        records.put(owner.id(), new LandlordStandingFacts(owner.id(), LandlordPartyState.ACTIVE, stops, phoneOrNull == null,
                phoneOrNull, discarded));
        if (phoneOrNull != null) {
            staffPhones.put(phoneOrNull, false);
        }
    }

    @Test
    void standings_usersOnly_noRecordOrPhoneAsked() {
        account(ACCOUNT, true, 3);
        account(OTHER_ACCOUNT, false, 5);

        Standings standings = owners.standings(Set.of(ACCOUNT), Set.of(ACCOUNT, OTHER_ACCOUNT));

        assertEquals(new OwnerStanding(true, false, 3), standings.ownerOfHome(ACCOUNT));
        assertEquals(5, standings.counterOf(OTHER_ACCOUNT));
        assertEquals(List.of("accounts [01ACCOUNT, 01OTHERACCOUNT]"), calls);
    }

    @Test
    void standings_recordsOnly_noAccountAsked() {
        record(RECORD, 2, PHONE);

        Standings standings = owners.standings(Set.of(RECORD), Set.of(RECORD));

        assertEquals(new OwnerStanding(true, false, 2), standings.ownerOfHome(RECORD));
        assertEquals(2, standings.counterOf(RECORD));
        assertEquals(List.of("records [01RECORD]", "phones [" + PHONE + "]"), calls);
    }

    /** A proof asks for the count of its record only. */
    @Test
    void standings_phonesOfHomesOnly() {
        record(RECORD, 2, PHONE);
        record(OTHER_RECORD, 7, OTHER_PHONE);

        Standings standings = owners.standings(Set.of(RECORD), Set.of(RECORD, OTHER_RECORD));

        assertEquals(7, standings.counterOf(OTHER_RECORD));
        assertTrue(standings.ownerOfHome(RECORD).usable());
        assertEquals(List.of("records [01OTHERRECORD, 01RECORD]", "phones [" + PHONE + "]"), calls);
    }

    @Test
    void standings_noPhone_notAsked() {
        record(RECORD, 2, null);

        Standings standings = owners.standings(Set.of(RECORD), Set.of());

        assertEquals(new OwnerStanding(true, true, 2), standings.ownerOfHome(RECORD));
        assertEquals(List.of("records [01RECORD]"), calls);
    }

    @Test
    void standings_accountWithoutAnswer_throwsWithoutTheId() {
        account(ACCOUNT, true, 3);

        Standings standings = owners.standings(Set.of(ACCOUNT, OTHER_ACCOUNT), Set.of());

        assertTrue(standings.ownerOfHome(ACCOUNT).usable());
        for (IllegalStateException missing : List.of(
                assertThrows(IllegalStateException.class, () -> standings.ownerOfHome(OTHER_ACCOUNT)),
                assertThrows(IllegalStateException.class, () -> standings.counterOf(OTHER_ACCOUNT)))) {
            assertFalse(missing.getMessage().contains(OTHER_ACCOUNT.id()), missing.getMessage());
        }
    }

    @Test
    void standings_recordWithoutAnswer_unknown() {
        Standings standings = owners.standings(Set.of(RECORD), Set.of(RECORD));

        assertEquals(OwnerStanding.UNKNOWN, standings.ownerOfHome(RECORD));
        assertEquals(-1, standings.counterOf(RECORD));
        assertEquals(OwnerStanding.UNKNOWN, standings.ownerOfHome(null));
        assertEquals(List.of("records [01RECORD]"), calls);
    }

    @Test
    void standings_phoneReadThrows_passesThrough() {
        record(RECORD, 2, PHONE);
        phoneFailure = new IllegalStateException("The read failed.");

        assertSame(phoneFailure, assertThrows(IllegalStateException.class, () -> owners.standings(Set.of(RECORD), Set.of())));
        assertSame(phoneFailure, assertThrows(IllegalStateException.class, () -> owners.standing(RECORD)));
    }

    /** A discarded record frees its phone, so two records can hold one: it is asked once, and no message quotes it. */
    @Test
    void standings_messageHoldsNoPhone() {
        record(RECORD, 2, PHONE);
        record(OTHER_RECORD, 0, PHONE, true);

        Standings standings = assertDoesNotThrow(() -> owners.standings(Set.of(RECORD, OTHER_RECORD), Set.of()));

        assertTrue(standings.ownerOfHome(RECORD).usable());
        assertFalse(standings.ownerOfHome(OTHER_RECORD).usable());
        assertEquals(List.of("records [01OTHERRECORD, 01RECORD]", "phones [" + PHONE + "]"), calls);
    }

    @Test
    void standings_sameAsOneByOne() {
        account(ACCOUNT, true, 3);
        account(OTHER_ACCOUNT, false, 5);
        record(RECORD, 2, PHONE);
        record(OTHER_RECORD, 7, null);
        OwnerRef onStaffPhone = OwnerRef.party("01STAFFPHONE");
        record(onStaffPhone, 1, OTHER_PHONE);
        staffPhones.put(OTHER_PHONE, true);
        OwnerRef missing = OwnerRef.party("01MISSING");
        Set<OwnerRef> all = Set.of(ACCOUNT, OTHER_ACCOUNT, RECORD, OTHER_RECORD, onStaffPhone, missing);

        Standings standings = owners.standings(all, all);

        for (OwnerRef owner : all) {
            assertEquals(owners.standing(owner), standings.ownerOfHome(owner), owner.id());
            assertEquals(owners.counter(owner), standings.counterOf(owner), owner.id());
        }
        assertEquals(owners.standing(null), standings.ownerOfHome(null));
        assertEquals(new OwnerStanding(true, false, 2), owners.standing(RECORD));
        assertEquals(new OwnerStanding(false, false, 1), owners.standing(onStaffPhone));
        assertEquals(new OwnerStanding(true, false, 3), owners.standing(ACCOUNT));
        assertEquals(7, owners.counter(OTHER_RECORD));
    }

    @Test
    void toString_hidesIdsAndPhone() {
        account(ACCOUNT, true, 3);
        record(RECORD, 2, PHONE);

        List<String> texts = List.of(owners.standings(Set.of(ACCOUNT, RECORD), Set.of()).toString(),
                records.get(RECORD.id()).toString(),
                new InventoryReadRepository.HoldingFacts(ACCOUNT.id(), "OWNER", "VERIFIED", null).toString(),
                new InventoryReadRepository.HoldingFacts(null, "OWNER", "VERIFIED", RECORD.id()).toString());

        for (String text : texts) {
            assertFalse(text.contains(ACCOUNT.id()) || text.contains(RECORD.id()) || text.contains(PHONE), text);
        }
        assertTrue(texts.getFirst().contains("Standings"), texts.getFirst());
    }
}
