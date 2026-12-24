package vn.sunvibe.acquisition.core.domain.model.notice;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Up to when the History was read for the notices of new work, and how many were written on the current day
 * (acquisition-owner-lead-queue-ui DS-D11, DS-D13, DS-D15). One for the whole system.
 */
public final class WorkNoticeState {

    private Instant coveredUntil;
    private LocalDate countedOn;
    private int notices;
    private int unassignedNotices;

    private WorkNoticeState(Instant coveredUntil, LocalDate countedOn, int notices, int unassignedNotices) {
        this.coveredUntil = coveredUntil;
        this.countedOn = countedOn;
        this.notices = notices;
        this.unassignedNotices = unassignedNotices;
    }

    /** Rebuilds the state from storage; both times may be null. */
    public static WorkNoticeState load(Instant coveredUntil, LocalDate countedOn, int notices, int unassignedNotices) {
        return new WorkNoticeState(coveredUntil, countedOn, notices, unassignedNotices);
    }

    /** The History is read up to this time; empty while no notices are written. */
    public Optional<Instant> coveredUntil() {
        return Optional.ofNullable(coveredUntil);
    }

    /** Forgets the time, so what happens from now until the next start is never announced (DS-D13). */
    public void stop() {
        coveredUntil = null;
    }

    /** Moves the time forward. An earlier one, from a server whose clock is behind, changes nothing (DS-20). */
    public void coverUntil(Instant until) {
        if (coveredUntil == null || until.isAfter(coveredUntil)) {
            coveredUntil = until;
        }
    }

    /** Starts the counts again when the day is another one. */
    public void startDay(LocalDate today) {
        if (!Objects.requireNonNull(today, "today").equals(countedOn)) {
            countedOn = today;
            notices = 0;
            unassignedNotices = 0;
        }
    }

    /** Whether the limit of the day is reached. */
    public boolean isFull(int maxPerDay) {
        return notices >= maxPerDay;
    }

    /** Whether one more notice of this kind fits; leads without an assignee get half of the day at most (DS-D15). */
    public boolean mayWrite(WorkNoticeKind kind, int maxPerDay) {
        return !isFull(maxPerDay)
                && (kind != WorkNoticeKind.LEAD_UNASSIGNED || unassignedNotices < maxPerDay / 2);
    }

    /** Counts a notice that was written. */
    public void wrote(WorkNoticeKind kind) {
        notices++;
        if (kind == WorkNoticeKind.LEAD_UNASSIGNED) {
            unassignedNotices++;
        }
    }

    /** The day in Vietnam that the counts belong to, or null. */
    public LocalDate countedOn() {
        return countedOn;
    }

    /** The notices of that day, of every kind. */
    public int notices() {
        return notices;
    }

    /** Those among them about leads without an assignee. */
    public int unassignedNotices() {
        return unassignedNotices;
    }
}
