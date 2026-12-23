package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.photo.PhotoJobErrorCode;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoJobClaim;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * In-memory photo jobs for the service tests, with the conditions of the adapter's statements: the fair order of the
 * claim, the fence of the token and one end per job. Each call is recorded in order.
 */
public class InMemoryListingPhotoJobRepository implements ListingPhotoJobDomainRepository {

    private final Map<String, Job> jobs = new LinkedHashMap<>();
    private final List<String> calls;

    public InMemoryListingPhotoJobRepository() {
        this(new ArrayList<>());
    }

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public InMemoryListingPhotoJobRepository(List<String> calls) {
        this.calls = calls;
    }

    public Optional<Job> job(String photoId) {
        return Optional.ofNullable(jobs.get(photoId));
    }

    /** Stores a job as if earlier runs had left it so, without recording a call. */
    public void put(Job job) {
        jobs.put(job.photoId(), job);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public void enqueue(String photoId, String uploadedBy, Instant now) {
        calls.add("enqueue");
        if (jobs.containsKey(photoId)) {
            throw new IllegalStateException("The photo has a job already.");
        }
        put(new Job(photoId, uploadedBy, true, 0, 0, now, null, null, null, null));
    }

    @Override
    public boolean existsDue(Instant now) {
        calls.add("existsDue");
        return jobs.values().stream().anyMatch(job -> job.isDue(now));
    }

    @Override
    public Optional<PhotoJobClaim> claimNext(Instant now, String token, Instant leaseUntil) {
        calls.add("claimNext");
        return jobs.values().stream().filter(job -> job.isDue(now))
                .min(Comparator.comparing(this::lastServed, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Job::dueAt).thenComparing(Job::photoId))
                .map(job -> new Job(job.photoId(), job.uploadedBy(), true, job.attempts() + 1, job.limitHits(),
                        leaseUntil, token, now, job.codeOrNull(), null))
                .map(job -> {
                    put(job);
                    return new PhotoJobClaim(job.photoId(), job.uploadedBy(), token, job.attempts(), job.limitHits());
                });
    }

    @Override
    public boolean renew(String photoId, String token, Instant leaseUntil, Instant now) {
        calls.add("renew");
        return held(photoId, token).filter(job -> job.dueAt().isAfter(now)).isPresent()
                && change(photoId, job -> job.waiting(leaseUntil, job.codeOrNull(), job.limitHits()));
    }

    @Override
    public boolean retry(String photoId, String token, Instant dueAt, PhotoJobErrorCode code, int limitHits,
                         Instant now) {
        calls.add("retry");
        return held(photoId, token).isPresent() && change(photoId, job -> job.waiting(dueAt, code, limitHits));
    }

    @Override
    public boolean finish(String photoId, String token, PhotoJobErrorCode codeOrNull, Instant now) {
        calls.add("finish");
        return held(photoId, token).isPresent() && change(photoId, job -> job.done(codeOrNull, now));
    }

    @Override
    public boolean close(String photoId, PhotoJobErrorCode code, Instant now) {
        calls.add("close");
        return job(photoId).filter(Job::pending).isPresent() && change(photoId, job -> job.done(code, now));
    }

    private Optional<Job> held(String photoId, String token) {
        return job(photoId).filter(job -> job.pending() && token.equals(job.leaseTokenOrNull()));
    }

    private boolean change(String photoId, UnaryOperator<Job> change) {
        jobs.computeIfPresent(photoId, (id, job) -> change.apply(job));
        return true;
    }

    private Instant lastServed(Job job) {
        return jobs.values().stream().filter(other -> other.uploadedBy().equals(job.uploadedBy()))
                .map(Job::lastRunAtOrNull).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    /** A job's row. */
    public record Job(String photoId, String uploadedBy, boolean pending, int attempts, int limitHits, Instant dueAt,
                      String leaseTokenOrNull, Instant lastRunAtOrNull, PhotoJobErrorCode codeOrNull,
                      Instant finishedAtOrNull) {

        private boolean isDue(Instant now) {
            return pending && !dueAt.isAfter(now);
        }

        private Job waiting(Instant until, PhotoJobErrorCode code, int hits) {
            return new Job(photoId, uploadedBy, true, attempts, hits, until, leaseTokenOrNull, lastRunAtOrNull, code, null);
        }

        private Job done(PhotoJobErrorCode code, Instant now) {
            return new Job(photoId, uploadedBy, false, attempts, limitHits, dueAt, null, lastRunAtOrNull, code, now);
        }
    }
}
