package vn.sunvibe.auth.core.domain.model.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-15, DS-25, DS-26: how many leads a staff notice is about, and their codes. */
class StaffNoticeDetailTest {

    private static List<String> codes(int count) {
        String alphabet = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
        return IntStream.range(0, count).mapToObj(i -> "SV-7K3M-Q9T" + alphabet.charAt(i)).toList();
    }

    @Test
    void detail_twentyCodes_keepsTenAndTheCount() {
        StaffNoticeDetail detail = StaffNoticeDetail.of(codes(20));

        assertEquals(20, detail.count());
        assertEquals(codes(10), detail.codes());
    }

    @Test
    void detail_text_readsBack() {
        StaffNoticeDetail twenty = StaffNoticeDetail.of(codes(20));
        assertEquals("20 " + String.join(" ", codes(10)), twenty.text());
        assertEquals(Optional.of(twenty), StaffNoticeDetail.parse(twenty.text()));

        StaffNoticeDetail one = StaffNoticeDetail.of(codes(1));
        assertEquals("1 SV-7K3M-Q9T2", one.text());
        assertEquals(Optional.of(one), StaffNoticeDetail.parse(one.text()));

        assertEquals(134, new StaffNoticeDetail(9999, codes(10)).text().length(), "fits the column of 200");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "20", "x SV-7K3M-Q9T2", "0 SV-7K3M-Q9T2", "-1 SV-7K3M-Q9T2", "2 SV-7K3M-Q9T2",
            "1 SV-7K3M-Q9T2 SV-7K3M-Q9T3", "1 0901234567", "1 SV-7K3M-Q9T2\n", "99999999999 SV-7K3M-Q9T2",
            "11 SV-7K3M-Q9T2 SV-7K3M-Q9T3 SV-7K3M-Q9T4 SV-7K3M-Q9T5 SV-7K3M-Q9T6 SV-7K3M-Q9T7 SV-7K3M-Q9T8 SV-7K3M-Q9T9"
                    + " SV-7K3M-Q9TA SV-7K3M-Q9TB SV-7K3M-Q9TC"})
    void detail_unreadable_isEmpty(String text) {
        assertEquals(Optional.empty(), StaffNoticeDetail.parse(text));
    }

    @Test
    void detail_wrongValues_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> StaffNoticeDetail.of(List.of()));
        assertThrows(IllegalArgumentException.class, () -> StaffNoticeDetail.of(List.of("0901234567")));
        assertThrows(IllegalArgumentException.class, () -> new StaffNoticeDetail(1, codes(2)));
    }

    @Test
    void detail_toString_namesNoCode() {
        String text = StaffNoticeDetail.of(codes(3)).toString();

        assertFalse(text.contains("SV-"), text);
        assertTrue(text.contains("3"), text);
    }
}
