package vn.sunvibe.auth.core.infrastructure.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import vn.sunvibe.auth.core.application.exception.auth.SendingMailFailedException;
import vn.sunvibe.auth.core.application.usecase.role.OwnerNoticeKind;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** auth-email-access spec 5.6, 4.10: the sender is configured, the link points home, and no line names an address. */
@ExtendWith(OutputCaptureExtension.class)
class EmailServiceTest {

    private static final String ADDRESS = "someone.private@example.com";
    private static final String FROM = "noreply@sunvibe.test";
    private static final String BASE_URL = "https://www.sunvibe.vn";

    /** Keeps the messages instead of opening a connection. */
    private static final class Outbox extends JavaMailSenderImpl {
        final List<MimeMessage> sent = new ArrayList<>();
        boolean failing;

        @Override
        protected void doSend(MimeMessage[] mimeMessages, Object[] originalMessages) {
            if (failing) {
                throw new MailSendException("Could not reach the server for " + ADDRESS);
            }
            sent.addAll(List.of(mimeMessages));
        }
    }

    private final Outbox outbox = new Outbox();
    private final EmailService service = new EmailService(outbox, FROM, BASE_URL);

    private static String raw(MimeMessage message) throws IOException, MessagingException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        message.writeTo(out);
        return out.toString(java.nio.charset.StandardCharsets.UTF_8).replace("=\r\n", "").replace("=3D", "=");
    }

    @Test
    void template_linkHasConfiguredOriginAndFragment() throws Exception {
        service.sendPasswordResetEmail(ADDRESS, "123456", "reset-token");

        String body = raw(outbox.sent.getFirst());
        assertTrue(body.contains(BASE_URL + "/reset-password#token=reset-token"), "the token travels in the fragment");
        assertFalse(body.contains("?token="), "never in a query string");
    }

    @Test
    void service_baseUrlWithTrailingSlash_makesOneSlash() throws Exception {
        new EmailService(outbox, FROM, BASE_URL + "/").sendPasswordResetEmail(ADDRESS, "123456", "reset-token");

        assertTrue(raw(outbox.sent.getFirst()).contains(BASE_URL + "/reset-password#token=reset-token"));
    }

    @Test
    void service_usesConfiguredFrom() throws Exception {
        service.sendRegistrationCodeEmail(ADDRESS, "123456");
        service.sendEmailBindCodeEmail(ADDRESS, "123456");
        service.sendEmailChangedNotice(ADDRESS);
        service.sendPasswordResetEmail(ADDRESS, "123456", "reset-token");

        for (MimeMessage message : outbox.sent) {
            assertEquals(FROM, message.getFrom()[0].toString());
        }
    }

    /** A subject shows on a lock screen, so a code never goes there. */
    @Test
    void service_codeNeverInTheSubject() throws Exception {
        service.sendRegistrationCodeEmail(ADDRESS, "123456");
        service.sendEmailBindCodeEmail(ADDRESS, "654321");

        assertFalse(outbox.sent.get(0).getSubject().contains("123456"));
        assertTrue(raw(outbox.sent.get(0)).contains("123456"));
        assertFalse(outbox.sent.get(1).getSubject().contains("654321"));
        assertTrue(raw(outbox.sent.get(1)).contains("654321"));
    }

    /**
     * Owner decision 2026-12-13, spelling 2026-12-19 (register SV-369): a mail names the product 43space. The © line of
     * the reset mail keeps the company's name, and links keep the domain, until the owner confirms them separately.
     */
    @Test
    void service_mailsSay43space_neverSunvibeButInTheCopyrightLine() throws Exception {
        java.time.Instant at = java.time.Instant.parse("2026-11-06T02:30:00Z");
        service.sendRegistrationCodeEmail(ADDRESS, "123456");
        service.sendEmailBindCodeEmail(ADDRESS, "123456");
        service.sendEmailChangedNotice(ADDRESS);
        assertEquals(List.of("Your 43space sign-up code", "Confirm your email for 43space",
                "Your 43space email was changed"), List.of(outbox.sent.get(0).getSubject(),
                outbox.sent.get(1).getSubject(), outbox.sent.get(2).getSubject()));
        assertEquals("Your 43space sign-up code is 123456. It expires in 10 minutes. If you did not ask to sign up,"
                + " ignore this message.", outbox.sent.get(0).getContent());
        assertEquals("Your code to use this email on your 43space account is 123456. It expires in 10 minutes. If you"
                + " did not ask for this, ignore this message.", outbox.sent.get(1).getContent());
        assertEquals("The email of your 43space account was changed, and this address no longer signs in. If you did not"
                + " do this, contact 43space.", outbox.sent.get(2).getContent());

        service.sendPasswordResetConfirmationEmail(ADDRESS);
        for (OwnerNoticeKind kind : OwnerNoticeKind.values()) {
            service.sendOwnerNotice(ADDRESS, kind.name(), at);
        }
        for (MimeMessage message : outbox.sent) {
            String text = message.getSubject() + "\n" + message.getContent();
            assertFalse(text.toLowerCase(java.util.Locale.ROOT).contains("sunvibe"), text);
        }

        String reset = EmailTemplate.getPasswordResetTemplate("123456", BASE_URL + "/reset-password#token=t");
        assertEquals(List.of("© Sunvibe. All rights reserved."), reset.replace(BASE_URL, "").lines()
                .filter(line -> line.toLowerCase(java.util.Locale.ROOT).contains("sunvibe"))
                .map(line -> line.replaceAll("<[^>]+>", "").strip()).toList());
    }

    @Test
    void service_noticeNamesNoAddress() throws Exception {
        service.sendEmailChangedNotice(ADDRESS);

        assertFalse(outbox.sent.getFirst().getContent().toString().contains("@"));
    }

    @Test
    void service_logsNoRecipient(CapturedOutput output) {
        service.sendRegistrationCodeEmail(ADDRESS, "123456");
        service.sendEmailBindCodeEmail(ADDRESS, "123456");
        service.sendEmailChangedNotice(ADDRESS);
        service.sendPasswordResetEmail(ADDRESS, "123456", "reset-token");
        service.sendPasswordResetConfirmationEmail(ADDRESS);

        assertFalse(output.getOut().contains(ADDRESS));
    }

    /** A mail exception can quote the address: only its class is logged. */
    @Test
    void service_failureLogsClassOnly_noAddress(CapturedOutput output) {
        outbox.failing = true;

        assertThrows(SendingMailFailedException.class, () -> service.sendRegistrationCodeEmail(ADDRESS, "123456"));
        assertThrows(SendingMailFailedException.class, () -> service.sendEmailBindCodeEmail(ADDRESS, "123456"));
        assertThrows(SendingMailFailedException.class, () -> service.sendEmailChangedNotice(ADDRESS));
        assertThrows(SendingMailFailedException.class, () -> service.sendPasswordResetEmail(ADDRESS, "123456", "t"));
        assertThrows(SendingMailFailedException.class, () -> service.sendPasswordResetConfirmationEmail(ADDRESS));

        assertFalse(output.getOut().contains(ADDRESS));
        assertTrue(output.getOut().contains("MailSendException"));
    }

    /** property-create intake A-12: fixed text with the kind, the time and what to do; no value from any request. */
    @Test
    void notify_textHoldsNoCodeLeadOrAddress() throws Exception {
        java.time.Instant at = java.time.Instant.parse("2026-11-06T02:30:00Z");
        for (String kind : List.of("OWNER_CONFIRMED", "OWNER_WITHDRAWN", "OWNER_CHECK_REFUSED")) {
            outbox.sent.clear();

            service.sendOwnerNotice(ADDRESS, kind, at);

            String body = (String) outbox.sent.getFirst().getContent();
            assertTrue(body.contains("2026-11-06 09:30"), "the time, in Vietnam: " + body);
            assertTrue(body.contains("If this was not you"), body);
            assertFalse(body.contains(ADDRESS), body);
            assertFalse(body.toLowerCase(java.util.Locale.ROOT).contains("code"), body);
            assertFalse(body.toLowerCase(java.util.Locale.ROOT).contains("lead"), body);
            assertFalse(body.toLowerCase(java.util.Locale.ROOT).contains("address"), body);
        }
    }

    /**
     * brokerage-agreement E05-S4 pin (U-16): the three property notices keep their exact subjects and bodies when a
     * kind with its own closing line is added.
     */
    @Test
    void notify_existingKinds_exactTexts() throws Exception {
        java.time.Instant at = java.time.Instant.parse("2026-11-06T02:30:00Z");
        String closing = " Time: 2026-11-06 09:30 (Vietnam time). If this was not you, contact 43space and change your"
                + " password.";
        List<List<String>> expected = List.of(
                List.of("OWNER_CONFIRMED", "You confirmed a property link",
                        "Your 43space account confirmed that you own a property." + closing),
                List.of("OWNER_WITHDRAWN", "You withdrew a property link",
                        "Your 43space account withdrew a property confirmation." + closing),
                List.of("OWNER_CHECK_REFUSED", "A property link could not be confirmed",
                        "43space could not confirm a property link for your account." + closing));
        for (List<String> kind : expected) {
            outbox.sent.clear();

            service.sendOwnerNotice(ADDRESS, kind.get(0), at);

            MimeMessage message = outbox.sent.getFirst();
            assertEquals(kind.get(1), message.getSubject(), kind.get(0));
            assertEquals(kind.get(2), message.getContent(), kind.get(0));
        }
    }

    /**
     * brokerage-agreement BR-17 (E05-S4 spec S4-D7, SD-8): a version waiting for the owner gets a neutral notice that only
     * invites a sign-in: no term, code, address, amount, agreement id or link, and its own closing line.
     */
    @Test
    void notify_agreementPending_neutralTextAndOwnClosing() throws Exception {
        service.sendOwnerNotice(ADDRESS, "AGREEMENT_PENDING", java.time.Instant.parse("2026-11-06T02:30:00Z"));

        MimeMessage message = outbox.sent.getFirst();
        String body = (String) message.getContent();
        assertEquals("A brokerage agreement is waiting for you", message.getSubject());
        assertEquals("43space sent you a brokerage agreement to read and answer. Sign in to your 43space account to read"
                + " it. Time: 2026-11-06 09:30 (Vietnam time). If you did not expect this, contact 43space.", body);
        assertTrue(body.contains("Sign in"), body);
        assertEquals(List.of("2026", "11", "06", "09", "30"),
                java.util.regex.Pattern.compile("\\d+").matcher(body.replace("43space", "")).results()
                        .map(java.util.regex.MatchResult::group).toList(), body);
        String folded = (message.getSubject() + " " + body).toLowerCase(java.util.Locale.ROOT);
        for (String word : List.of("code", "lead", "address", "unit", "vnd", "%", "http")) {
            assertFalse(folded.contains(word), word + " in " + body);
        }
        assertFalse(body.contains(ADDRESS), body);
    }

    /**
     * brokerage-agreement E05-S6 spec S6-D13, NT-1 (BR-17): the activation notice is neutral and only invites a sign-in:
     * no term, code, address, amount, contract number or link, and its own closing line.
     */
    @Test
    void notify_agreementActivated_neutralTextAndOwnClosing() throws Exception {
        service.sendOwnerNotice(ADDRESS, "AGREEMENT_ACTIVATED", java.time.Instant.parse("2026-11-06T02:30:00Z"));

        MimeMessage message = outbox.sent.getFirst();
        String body = (String) message.getContent();
        assertEquals("A brokerage agreement is in effect", message.getSubject());
        assertEquals("A brokerage agreement you confirmed was signed and activated by 43space. Sign in to your 43space"
                + " account to read it. Time: 2026-11-06 09:30 (Vietnam time). If you did not expect this, contact"
                + " 43space.", body);
        assertEquals(List.of("2026", "11", "06", "09", "30"),
                java.util.regex.Pattern.compile("\\d+").matcher(body.replace("43space", "")).results()
                        .map(java.util.regex.MatchResult::group).toList(), body);
        String folded = (message.getSubject() + " " + body).toLowerCase(java.util.Locale.ROOT);
        for (String word : List.of("code", "lead", "address", "unit", "vnd", "%", "http", "number", "document")) {
            assertFalse(folded.contains(word), word + " in " + body);
        }
        assertFalse(body.contains(ADDRESS), body);
    }

    /**
     * property-create BR-30 (paper-owner spec 9.1): staff recorded the withdrawal, so the notice does not say that the
     * account withdrew or that its password needs a change; it names no lead, place, colleague or channel.
     */
    @Test
    void notify_withdrawalRecorded_neutralTextAndOwnClosing() throws Exception {
        service.sendOwnerNotice(ADDRESS, "OWNER_WITHDRAWAL_RECORDED", java.time.Instant.parse("2026-11-06T02:30:00Z"));

        MimeMessage message = outbox.sent.getFirst();
        String body = (String) message.getContent();
        assertEquals("A property withdrawal was recorded", message.getSubject());
        assertEquals("43space recorded that you withdrew a property. Time: 2026-11-06 09:30 (Vietnam time). If this is not"
                + " right, contact 43space.", body);
        String folded = (message.getSubject() + " " + body).toLowerCase(java.util.Locale.ROOT);
        for (String word : List.of("password", "code", "lead", "address", "staff", "phone", "http")) {
            assertFalse(folded.contains(word), word + " in " + body);
        }
        assertFalse(body.contains(ADDRESS), body);
    }

    /** D5-7: a refusal is neutral; the account never reads it as a withdrawal of its own. */
    @Test
    void notify_refusalIsNeverAWithdrawal() throws Exception {
        service.sendOwnerNotice(ADDRESS, "OWNER_CHECK_REFUSED", java.time.Instant.parse("2026-11-06T02:30:00Z"));

        String body = (String) outbox.sent.getFirst().getContent();
        assertFalse(body.toLowerCase(java.util.Locale.ROOT).contains("withdrew"), body);
    }

    @Test
    void service_failure_exceptionQuotesNoAddress() {
        outbox.failing = true;

        SendingMailFailedException failed = assertThrows(SendingMailFailedException.class,
                () -> service.sendRegistrationCodeEmail(ADDRESS, "123456"));

        assertFalse(failed.getMessage().contains(ADDRESS));
    }

    /** acquisition-owner-lead-queue-ui spec section 5: the three staff notices, word for word, with one link each. */
    @ParameterizedTest
    @MethodSource("staffNotices")
    void staffNotice_eachKind_subjectAndText(StaffNoticeKind kind, String subject, String text) throws Exception {
        StaffNoticeDetail detail = StaffNoticeDetail.of(List.of("SV-7K3M-Q9TX", "SV-7K3M-Q9TY"));
        for (String base : List.of(BASE_URL, BASE_URL + "/")) {
            outbox.sent.clear();

            new EmailService(outbox, FROM, base).sendStaffNotice(ADDRESS, kind, detail);

            MimeMessage message = outbox.sent.getFirst();
            assertEquals(subject, message.getSubject());
            assertEquals(text, message.getContent());
            assertEquals(FROM, message.getFrom()[0].toString());
            assertEquals(ADDRESS, message.getAllRecipients()[0].toString());
        }
    }

    static Stream<Arguments> staffNotices() {
        return Stream.of(
                Arguments.of(StaffNoticeKind.LEAD_ASSIGNED, "New leads for you",
                        "You have 2 new lead(s) in 43space: SV-7K3M-Q9TX, SV-7K3M-Q9TY. Open your leads: "
                                + BASE_URL + "/workspace/owner-leads?scope=mine"),
                Arguments.of(StaffNoticeKind.SURVEY_REVIEW_WAITING, "Surveys waiting for review",
                        "2 survey(s) in 43space wait for a review, leads SV-7K3M-Q9TX, SV-7K3M-Q9TY. Open them: "
                                + BASE_URL + "/workspace/surveys?scope=all&tab=reviews"),
                Arguments.of(StaffNoticeKind.LEAD_UNASSIGNED, "New leads to assign",
                        "2 new lead(s) in 43space have no assignee: SV-7K3M-Q9TX, SV-7K3M-Q9TY. Open them: "
                                + BASE_URL + "/workspace/owner-leads?scope=all&status=NEW"));
    }

    @Test
    void staffNotice_twentyLeads_tenCodesAndTheRest() throws Exception {
        List<String> codes = "23456789ABCDEFGHJKLM".chars().mapToObj(c -> "SV-7K3M-Q9T" + (char) c).toList();

        service.sendStaffNotice(ADDRESS, StaffNoticeKind.LEAD_ASSIGNED, StaffNoticeDetail.of(codes));

        assertEquals("You have 20 new lead(s) in 43space: " + String.join(", ", codes.subList(0, 10))
                + " and 10 more. Open your leads: " + BASE_URL + "/workspace/owner-leads?scope=mine",
                outbox.sent.getFirst().getContent());
    }

    @Test
    void staffNotice_log_namesNoCodeAndNoAddress(CapturedOutput output) {
        StaffNoticeDetail detail = StaffNoticeDetail.of(List.of("SV-7K3M-Q9TX"));
        service.sendStaffNotice(ADDRESS, StaffNoticeKind.LEAD_ASSIGNED, detail);
        outbox.failing = true;
        assertThrows(SendingMailFailedException.class,
                () -> service.sendStaffNotice(ADDRESS, StaffNoticeKind.LEAD_ASSIGNED, detail));

        assertTrue(output.getOut().contains("auth.mail.sent kind=staff-notice"), output.getOut());
        assertTrue(output.getOut().contains("auth.mail.failed kind=staff-notice"), output.getOut());
        assertFalse(output.getAll().contains(ADDRESS));
        assertFalse(output.getAll().contains("SV-7K3M"));
    }

    @Test
    void staffNoticeText_toString_namesNoCode() {
        String shown = StaffNoticeText.of(StaffNoticeKind.LEAD_ASSIGNED, StaffNoticeDetail.of(List.of("SV-7K3M-Q9TX")),
                "https://www.sunvibe.vn").toString();

        assertFalse(shown.contains("SV-7K3M-Q9TX"), shown);
    }
}
