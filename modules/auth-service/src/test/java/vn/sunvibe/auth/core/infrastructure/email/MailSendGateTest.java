package vn.sunvibe.auth.core.infrastructure.email;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** auth-email-access spec 5.6, R-7: four sends at a time, a budget per hour, and a refusal that never waits. */
@ExtendWith(OutputCaptureExtension.class)
class MailSendGateTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-05T10:15:00Z"));

    @Test
    void gate_bulkheadFull_refusesAtOnce(CapturedOutput output) {
        MailSendGate gate = new MailSendGate(300, now::get);
        for (int i = 0; i < 4; i++) {
            assertTrue(gate.tryEnter());
        }

        assertFalse(gate.tryEnter());

        assertTrue(output.getOut().contains("auth.mail.refused reason=bulkhead"));
    }

    @Test
    void gate_leave_opensAPlace() {
        MailSendGate gate = new MailSendGate(300, now::get);
        for (int i = 0; i < 4; i++) {
            gate.tryEnter();
        }

        gate.leave();

        assertTrue(gate.tryEnter());
    }

    @Test
    void gate_overBudget_refuses(CapturedOutput output) {
        MailSendGate gate = new MailSendGate(2, now::get);
        assertTrue(gate.tryCharge());
        assertTrue(gate.tryCharge());

        assertFalse(gate.tryCharge());

        assertTrue(output.getOut().contains("auth.mail.refused reason=budget"));
    }

    @Test
    void gate_nextHour_budgetIsBack() {
        MailSendGate gate = new MailSendGate(1, now::get);
        gate.tryCharge();
        assertFalse(gate.tryCharge());

        now.set(now.get().plus(Duration.ofHours(1)));

        assertTrue(gate.tryCharge());
    }

    /** Entering charges nothing: a throttled request costs no budget. */
    @Test
    void gate_enterWithoutCharge_budgetUntouched() {
        MailSendGate gate = new MailSendGate(1, now::get);
        assertTrue(gate.tryEnter());
        gate.leave();

        assertTrue(gate.tryCharge());
    }

    /** acquisition-owner-lead-queue-ui DS-24b: staff notices have a share of their own. */
    @ParameterizedTest
    @CsvSource({"3, 0", "4, 1", "10, 3", "300, 90"})
    void staff_share_perHour(int maxPerHour, int share) {
        MailSendGate gate = new MailSendGate(maxPerHour, now::get);
        for (int i = 0; i < share; i++) {
            assertTrue(gate.staffShareLeft());
            assertTrue(gate.tryChargeStaff());
        }

        assertFalse(gate.staffShareLeft());
        assertFalse(gate.tryChargeStaff());
        assertTrue(gate.tryCharge(), "other mail goes");
    }

    @Test
    void staff_allMailAtSeventyPercent_isRefused_otherMailGoes() {
        MailSendGate gate = new MailSendGate(10, now::get);
        for (int i = 0; i < 6; i++) {
            assertTrue(gate.tryCharge());
        }
        assertTrue(gate.tryChargeStaff(), "the seventh of ten");

        assertFalse(gate.staffShareLeft());
        assertFalse(gate.tryChargeStaff());
        for (int i = 0; i < 3; i++) {
            assertTrue(gate.tryCharge());
        }
        assertFalse(gate.tryCharge());
    }

    @Test
    void staff_countsInTheCommonFigure() {
        MailSendGate gate = new MailSendGate(10, now::get);
        for (int i = 0; i < 3; i++) {
            assertTrue(gate.tryChargeStaff());
        }

        for (int i = 0; i < 7; i++) {
            assertTrue(gate.tryCharge());
        }
        assertFalse(gate.tryCharge(), "three staff notices and seven others are ten");
    }

    @Test
    void staff_oneFreePlace_isLeftToOtherMail() {
        MailSendGate gate = new MailSendGate(300, now::get);
        assertTrue(gate.tryEnter());
        assertTrue(gate.tryEnter());
        assertTrue(gate.tryEnterStaff(), "two places are free");

        assertFalse(gate.tryEnterStaff());
        assertTrue(gate.tryEnter());
    }

    @Test
    void staff_afterLeave_fourPlacesAreBack() {
        MailSendGate gate = new MailSendGate(300, now::get);
        assertTrue(gate.tryEnterStaff());

        gate.leave();

        for (int i = 0; i < 4; i++) {
            assertTrue(gate.tryEnter());
        }
        assertFalse(gate.tryEnter());
    }

    @Test
    void staff_nextHour_shareIsBack() {
        MailSendGate gate = new MailSendGate(4, now::get);
        assertTrue(gate.tryChargeStaff());
        assertFalse(gate.tryChargeStaff());

        now.set(now.get().plus(Duration.ofHours(1)));

        assertTrue(gate.staffShareLeft());
        assertTrue(gate.tryChargeStaff());
    }

    @Test
    void staff_twoThreads_neverPassTheShare() throws Exception {
        for (int round = 0; round < 50; round++) {
            MailSendGate gate = new MailSendGate(10, now::get);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger went = new AtomicInteger();
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                Thread thread = new Thread(() -> {
                    awaitQuietly(start);
                    if (gate.tryChargeStaff()) {
                        went.incrementAndGet();
                    }
                });
                threads.add(thread);
                thread.start();
            }
            start.countDown();
            for (Thread thread : threads) {
                thread.join(10_000);
            }

            assertEquals(3, went.get());
        }
    }

    @Test
    void staff_shareZero_warnsAtStart(CapturedOutput output) {
        new MailSendGate(4, now::get);
        assertFalse(output.getOut().contains("auth.mail.staff-off"));

        new MailSendGate(3, now::get);

        assertTrue(output.getOut().contains("auth.mail.staff-off reason=share-zero"), output.getOut());
    }

    @Test
    void staff_refusal_isNotLoggedAsRefused(CapturedOutput output) {
        MailSendGate gate = new MailSendGate(3, now::get);
        for (int i = 0; i < 3; i++) {
            gate.tryEnter();
        }

        assertFalse(gate.tryEnterStaff());
        assertFalse(gate.tryChargeStaff());
        assertFalse(gate.staffShareLeft());

        assertFalse(output.getOut().contains("auth.mail.refused"), output.getOut());
    }

    /** A staff notice never holds two places, not for a moment: with two taken, other mail always finds one. */
    @Test
    void staff_entersAndLeaves_otherMailIsNeverRefused() throws Exception {
        MailSendGate gate = new MailSendGate(300, now::get);
        gate.tryEnter();
        gate.tryEnter();
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean done = new AtomicBoolean();
        Thread staff = new Thread(() -> {
            awaitQuietly(start);
            while (!done.get()) {
                if (gate.tryEnterStaff()) {
                    gate.leave();
                }
            }
        });
        staff.start();
        start.countDown();
        int refused = 0;
        for (int i = 0; i < 200_000; i++) {
            if (gate.tryEnter()) {
                gate.leave();
            } else {
                refused++;
            }
        }
        done.set(true);
        staff.join(10_000);

        assertEquals(0, refused);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
