package vn.sunvibe.auth.core.testsupport;

import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Stream;

/** Hand-written fake; stores copies like a database. */
public class InMemoryEmailNotificationRepository implements EmailNotificationRepository {

    private final Map<Long, EmailNotification> rows = new LinkedHashMap<>();

    @Override
    public void save(EmailNotification notification) {
        rows.put(notification.getId(), copy(notification, notification.getNextAttemptAt()));
    }

    @Override
    public List<EmailNotification> claimDue(Instant now, int limit, Instant claimedUntil) {
        return claim(due(now, n -> !isStaff(n)).sorted(Comparator.comparing(EmailNotification::getNextAttemptAt)), limit,
                claimedUntil);
    }

    @Override
    public List<EmailNotification> claimDueStaff(Instant now, int limit, Instant claimedUntil) {
        return claim(due(now, InMemoryEmailNotificationRepository::isStaff)
                .sorted(Comparator.comparing((EmailNotification n) -> StaffNoticeKind.valueOf(n.getKind()))
                        .thenComparing(EmailNotification::getCreatedAt).thenComparing(EmailNotification::getId)), limit,
                claimedUntil);
    }

    @Override
    public void releaseStaff(List<Long> ids, Instant claimedUntil, Instant dueAt) {
        ids.forEach(id -> rows.computeIfPresent(id,
                (key, n) -> n.getNextAttemptAt().equals(claimedUntil) ? copy(n, dueAt) : n));
    }

    @Override
    public int deleteStaffWrittenBefore(Instant cutoff) {
        int before = rows.size();
        rows.values().removeIf(n -> isStaff(n) && n.getCreatedAt().isBefore(cutoff));
        return before - rows.size();
    }

    @Override
    public int countDueStaff(Instant now) {
        return (int) due(now, InMemoryEmailNotificationRepository::isStaff).count();
    }

    private static boolean isStaff(EmailNotification notification) {
        return Stream.of(StaffNoticeKind.values()).anyMatch(kind -> kind.name().equals(notification.getKind()));
    }

    private Stream<EmailNotification> due(Instant now, Predicate<EmailNotification> which) {
        return rows.values().stream().filter(which).filter(n -> !n.getNextAttemptAt().isAfter(now));
    }

    private List<EmailNotification> claim(Stream<EmailNotification> ordered, int limit, Instant claimedUntil) {
        List<EmailNotification> due = ordered.limit(limit).toList();
        List<EmailNotification> claimed = new ArrayList<>();
        for (EmailNotification notification : due) {
            EmailNotification moved = copy(notification, claimedUntil);
            rows.put(moved.getId(), moved);
            claimed.add(copy(moved, claimedUntil));
        }
        return claimed;
    }

    @Override
    public void delete(Long id) {
        rows.remove(id);
    }

    public List<EmailNotification> all() {
        return List.copyOf(rows.values());
    }

    /** Makes every row due. */
    public void makeDue(Instant now) {
        rows.replaceAll((id, n) -> copy(n, now));
    }

    private static EmailNotification copy(EmailNotification n, Instant nextAttemptAt) {
        return EmailNotification.load(n.getId(), n.getUserId(), n.getKind(), n.getDestination(), n.getCreatedAt(),
                n.getAttempts(), nextAttemptAt, n.getDetail());
    }
}
