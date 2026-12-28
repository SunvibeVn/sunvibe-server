package vn.sunvibe.property.core.domain.model.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A landlord's withdrawal of one home as staff recorded it (property-create paper-owner spec 4.7). */
class OwnerWithdrawalTest {

    private static final Instant NOW = Instant.parse("2026-12-27T02:00:00Z");
    private static final WithdrawalReport REPORT = new WithdrawalReport(LocalDate.of(2026, 12, 26), WithdrawalChannel.PHONE_CALL,
            WithdrawalInformant.LANDLORD);

    @Test
    void new_missingPart_throws() {
        assertThrows(IllegalArgumentException.class, () -> new OwnerWithdrawal(7, null, "01LEAD", REPORT, "01SALE", NOW));
        assertThrows(IllegalArgumentException.class, () -> new OwnerWithdrawal(7, "01ROW", null, REPORT, "01SALE", NOW));
        assertThrows(IllegalArgumentException.class, () -> new OwnerWithdrawal(7, "01ROW", "01LEAD", null, "01SALE", NOW));
        assertThrows(IllegalArgumentException.class, () -> new OwnerWithdrawal(7, "01ROW", "01LEAD", REPORT, null, NOW));
        assertThrows(IllegalArgumentException.class, () -> new OwnerWithdrawal(7, "01ROW", "01LEAD", REPORT, "01SALE", null));
    }

    /** Who told us, when and how is read by managers only: it stays out of every line that prints the withdrawal. */
    @Test
    void print_idsOnly() {
        assertEquals("OwnerWithdrawal[7 01LEAD]", new OwnerWithdrawal(7, "01ROW", "01LEAD", REPORT, "01SALE", NOW).toString());
    }
}
