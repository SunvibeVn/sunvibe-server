package vn.sunvibe.listing.core.testsupport;

import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoDeletePort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoSweepPort;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.media.common.VariantKind;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * The public photo store for the service tests, behind its three ports (listing-publish E06-S14 spec 5.8): the objects in
 * the order of their keys, each call recorded with the time it was given. A call inside a transaction is refused, because
 * no lock of the database may wait for a store.
 */
public class RecordingPublicPhotoStore implements PublicPhotoPutPort, PublicPhotoDeletePort, PublicPhotoSweepPort {

    /** How many keys a page of {@link #list} holds. */
    public int pageSize = 1_000;
    /** Runs as a call begins, with what is recorded of it; it may fail the call or take time. */
    public Consumer<String> before = call -> {
    };
    /** The objects by their keys. */
    public final TreeMap<String, byte[]> objects = new TreeMap<>();
    private final List<String> calls;
    private final List<Duration> given = new ArrayList<>();

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public RecordingPublicPhotoStore(List<String> calls) {
        this.calls = calls;
    }

    /** The time each call was given, in order. */
    public List<Duration> given() {
        return List.copyOf(given);
    }

    @Override
    public Outcome put(String imageId, VariantKind kind, byte[] content, Duration atMost) {
        begin("put " + kind, atMost);
        return objects.putIfAbsent(PhotoCopy.keyOf(imageId, kind), content) == null ? Outcome.CREATED : Outcome.KEY_TAKEN;
    }

    @Override
    public void delete(Collection<String> keys, Duration atMost) {
        begin("delete " + keys, atMost);
        keys.forEach(objects::remove);
    }

    @Override
    public KeyPage list(String startAfterOrNull, Duration atMost) {
        begin("list " + startAfterOrNull, atMost);
        List<String> after = List.copyOf(startAfterOrNull == null ? objects.keySet()
                : objects.tailMap(startAfterOrNull, false).keySet());
        return new KeyPage(after.subList(0, Math.min(pageSize, after.size())), after.size() > pageSize);
    }

    private void begin(String call, Duration atMost) {
        refuseTransaction();
        calls.add(call);
        given.add(atMost);
        before.accept(call);
    }

    /** An {@link AssertionError}, so that no boundary of the code under test takes it for a failure of the store. */
    static void refuseTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new AssertionError("a store or the image host was called inside a transaction");
        }
    }
}
