package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.usecase.EndedListingsPage;
import vn.sunvibe.listing.core.application.usecase.ListingAgreementEndUseCase;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The system archive's use case for the consumer's and the job's unit tests (listing-publish E06-S9 plan E06S9-P7): by
 * default it archives nothing ({@link #archiveEndedOfUnit} answers 0) and answers an empty page that is not full; the
 * test tells it which pages to answer, which page read and which archive fail. It records each call, opens no
 * transaction and touches no repository.
 */
public class RecordingAgreementEndUseCase implements ListingAgreementEndUseCase {

    private final List<String> calls = new ArrayList<>();
    private final List<Instant> instants = new ArrayList<>();
    private final List<EndedListingsPage> pages = new ArrayList<>();
    private final Set<Integer> failingPages = new HashSet<>();
    private final Set<String> failingArchives = new HashSet<>();
    private int pageReads;

    /** The pages the next reads answer, in order; after them an empty page that is not full. */
    public RecordingAgreementEndUseCase answerPages(EndedListingsPage... answered) {
        pages.addAll(List.of(answered));
        return this;
    }

    /** The page read of that index (from 0) throws. */
    public RecordingAgreementEndUseCase failPage(int index) {
        failingPages.add(index);
        return this;
    }

    /** The archive of that listing throws. */
    public RecordingAgreementEndUseCase failArchive(String listingId) {
        failingArchives.add(listingId);
        return this;
    }

    /** "archiveEndedOfUnit unit", "endedAfter cursor limit" and "archiveIfEnded id", in call order. */
    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** The instant of each call of {@link #calls()}, in the same order. */
    public List<Instant> instants() {
        return List.copyOf(instants);
    }

    @Override
    public int archiveEndedOfUnit(String unitId, Instant now) {
        calls.add("archiveEndedOfUnit " + unitId);
        instants.add(now);
        return 0;
    }

    @Override
    public EndedListingsPage endedAfter(String afterIdOrNull, int limit, Instant now) {
        calls.add("endedAfter " + afterIdOrNull + " " + limit);
        instants.add(now);
        int index = pageReads++;
        if (failingPages.contains(index)) {
            throw new IllegalStateException("a page read failed");
        }
        return index < pages.size() ? pages.get(index) : new EndedListingsPage(List.of(), null, false);
    }

    @Override
    public boolean archiveIfEnded(String listingId, Instant now) {
        calls.add("archiveIfEnded " + listingId);
        instants.add(now);
        if (failingArchives.contains(listingId)) {
            throw new IllegalStateException("an archive failed");
        }
        return true;
    }
}
