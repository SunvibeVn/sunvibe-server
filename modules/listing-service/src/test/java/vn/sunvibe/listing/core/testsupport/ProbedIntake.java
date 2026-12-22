package vn.sunvibe.listing.core.testsupport;

import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoProcessingReadiness;

import java.util.ArrayList;
import java.util.List;

/**
 * The {@link PhotoHealthProbes} a service under test is given, over clients, repositories and transactions of their own
 * (listing-publish E06-S13 spec 5.5): what the probes ask and write stays out of the calls and the transactions the test
 * counts for its service, unless it hands over one list for both. Every client passes and the intake is open by default.
 */
public final class ProbedIntake {

    /** What the probes asked and wrote, in order. */
    public final List<String> calls;
    public final InMemoryMediaStore store;
    public final ScriptedScanner scanner;
    public final ScriptedNormalizer normalizer;
    public final InMemoryPhotoIntakeHealthRepository health;
    public final PhotoHealthProbes probes;

    public ProbedIntake(boolean processingOn) {
        this(processingOn, new ArrayList<>());
    }

    /** With the list the service's own fakes record in, so a test sees the order across both. */
    public ProbedIntake(boolean processingOn, List<String> calls) {
        this.calls = calls;
        store = new InMemoryMediaStore(calls);
        scanner = new ScriptedScanner(calls);
        normalizer = new ScriptedNormalizer(calls);
        health = new InMemoryPhotoIntakeHealthRepository(calls);
        ListingPhotoClients clients = new ListingPhotoClients(store, processingOn ? scanner : null,
                processingOn ? normalizer : null);
        probes = new PhotoHealthProbes(clients, new PhotoProcessingReadiness(clients), health,
                new InMemoryListingPhotoReadCountRepository(calls), new InMemoryListingPhotoJobRepository(calls),
                new TransactionTemplate(new NoDatabaseTransactions()));
    }

    /** The probes the clients were asked for since the last look. */
    public List<String> probedAndClear() {
        List<String> probed = calls.stream().filter(call -> call.contains(".probe")).toList();
        calls.clear();
        return probed;
    }
}
