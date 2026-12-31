package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.media.PhotoVariantReadPort;
import vn.sunvibe.media.common.VariantKind;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The private files of photos for the tests of their public copies (listing-publish E06-S14 spec 5.8): those a test gives,
 * cut as the adapter cuts them. A read inside a transaction is refused.
 */
public class StubPhotoVariantReadPort implements PhotoVariantReadPort {

    /** Runs as a read begins, with the file it asks for; it may fail the read or take time. */
    public Consumer<VariantKind> before = kind -> {
    };
    private final Map<String, byte[]> files = new HashMap<>();
    private final List<String> calls;

    /** Records its calls in the list given, so a test sees them in order among those of other fakes. */
    public StubPhotoVariantReadPort(List<String> calls) {
        this.calls = calls;
    }

    public void file(String photoId, VariantKind kind, byte[] content) {
        files.put(photoId + " " + kind, content);
    }

    public void remove(String photoId, VariantKind kind) {
        files.remove(photoId + " " + kind);
    }

    @Override
    public Optional<byte[]> read(String photoId, int attempt, VariantKind kind, long sizeBytes) {
        RecordingPublicPhotoStore.refuseTransaction();
        calls.add("read " + kind);
        before.accept(kind);
        return Optional.ofNullable(files.get(photoId + " " + kind))
                .map(content -> Arrays.copyOf(content, Math.min(content.length, Math.toIntExact(sizeBytes + 1))));
    }
}
