package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.scan.MalwareScanner;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A scanner that answers what the test says, clean and passed by default; a supplier that throws is a scanner that
 * fails. Its calls go into the given list as {@code scanner.scan} and {@code scanner.probe}, as
 * {@link InMemoryMediaStore} records the store's.
 */
public final class ScriptedScanner implements MalwareScanner {

    private final List<String> calls;
    public Supplier<ScanVerdict> verdict = () -> ScanVerdict.CLEAN;
    public Supplier<ProbeResult> probe = () -> ProbeResult.PASSED;
    /** Runs at the start of every call with its text; what it throws is the call's failure. */
    public Consumer<String> onCall = call -> { };
    /** The bytes of the last scan. */
    public byte[] scanned;

    public ScriptedScanner(List<String> calls) {
        this.calls = calls;
    }

    @Override
    public ScanVerdict scan(InputStream content) {
        InMemoryMediaStore.record("scanner.scan", calls, onCall);
        try {
            scanned = content.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return verdict.get();
    }

    @Override
    public ProbeResult probe(Instant now) {
        InMemoryMediaStore.record("scanner.probe", calls, onCall);
        return probe.get();
    }
}
