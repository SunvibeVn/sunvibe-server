package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.common.SourceFormat;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.processor.ImageNormalizer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A processor that answers what the test says: a JPEG, its three copies and a passed probe by default; a supplier that
 * throws is a processor that fails. Its calls go into the given list as {@code processor.detect},
 * {@code processor.normalize} and {@code processor.probe}, as {@link InMemoryMediaStore} records the store's.
 */
public final class ScriptedNormalizer implements ImageNormalizer {

    public static final String VERSION = "test-processor:1";
    /** The copies of {@link #result}'s default answer. */
    public static final List<NormalizedVariant> VARIANTS = List.of(variant(VariantKind.FULL, 4_000, 3_000),
            variant(VariantKind.PREVIEW, 1_600, 1_200), variant(VariantKind.THUMBNAIL, 400, 300));

    private final List<String> calls;
    public Supplier<Optional<SourceFormat>> format = () -> Optional.of(SourceFormat.JPEG);
    public Supplier<NormalizeResult> result = () -> new NormalizeResult.Normalized(4_000, 3_000, VARIANTS);
    public Supplier<ProbeResult> probe = () -> ProbeResult.PASSED;
    /** Runs at the start of every call with its text; what it throws is the call's failure. */
    public Consumer<String> onCall = call -> { };
    /** The bytes of the last call. */
    public byte[] received;

    public ScriptedNormalizer(List<String> calls) {
        this.calls = calls;
    }

    @Override
    public Optional<SourceFormat> detect(InputStream source, long length) {
        InMemoryMediaStore.record("processor.detect", calls, onCall);
        receive(source, length);
        return format.get();
    }

    @Override
    public NormalizeResult normalize(InputStream source, long length) {
        InMemoryMediaStore.record("processor.normalize", calls, onCall);
        receive(source, length);
        return result.get();
    }

    @Override
    public ProbeResult probe() {
        InMemoryMediaStore.record("processor.probe", calls, onCall);
        return probe.get();
    }

    @Override
    public String processorVersion() {
        return VERSION;
    }

    private void receive(InputStream source, long length) {
        try {
            received = source.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (received.length != length) {
            throw new IllegalArgumentException("the declared length is not the content's");
        }
    }

    private static NormalizedVariant variant(VariantKind kind, int width, int height) {
        return new NormalizedVariant(kind, width, height, ("the copy " + kind).getBytes(StandardCharsets.UTF_8));
    }
}
